package com.myapp.expensetracker

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInference.LlmInferenceOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL

/**
 * Scans older bank emails, from before email tracking was turned on.
 *
 * ML Kit and the email rules read the amount. The on-device model only settles what they
 * can't: which way the money went, and the category. It never supplies an
 * amount, so it can't invent one.
 */
class LazySyncManager(private val context: Context) {
    private val database = AppDatabase.getDatabase(context)

    internal data class Answer(val isDebit: Boolean, val category: String)

    data class SyncProgress(
        val message: String,
        val current: Int = 0,
        val total: Int = 0,
        val added: Int = 0
    )

    companion object {
        private const val MODEL_URL = "https://huggingface.co/rperuman/gemma-2b-it-cpu-int4.bin/resolve/main/gemma-2b-it-cpu-int4.bin"
        private const val MODEL_FILE_NAME = "gemma.bin"

        /** An email and the SMS about the same payment can be minutes apart. */
        private const val SMS_MATCH_WINDOW_MS = 15 * 60 * 1000L

        /** Null means the model says it isn't a completed transaction. */
        internal fun parseAnswer(response: String): Answer? {
            if (response.trim().startsWith("INVALID", ignoreCase = true)) return null
            val isDebit = Regex("""\b(DEBIT|CREDIT)\b""", RegexOption.IGNORE_CASE)
                .find(response)?.value?.equals("DEBIT", ignoreCase = true) ?: return null
            val category = Regex("""CATEGORY:\s*([a-zA-Z]+)""", RegexOption.IGNORE_CASE)
                .find(response)?.groupValues?.get(1).orEmpty()
            return Answer(
                isDebit = isDebit,
                category = CATEGORIES.firstOrNull { it.equals(category, ignoreCase = true) }
                    ?: "Other"
            )
        }

        private val CATEGORIES = listOf(
            "Dining", "Transport", "Groceries", "Shopping", "Bills", "Entertainment", "Health"
        )
    }

    suspend fun syncEmails(
        startDate: Long,
        endDate: Long,
        onProgress: suspend (SyncProgress) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val label = EmailSource.current(context).label
            if (label.isBlank()) throw GmailException("Choose a Gmail label first.")

            onProgress(SyncProgress("Checking AI model..."))
            val modelFile = File(context.filesDir, MODEL_FILE_NAME)
            if (!modelFile.exists()) {
                downloadModel(modelFile) { status ->
                    runBlocking { onProgress(SyncProgress(status)) }
                }
            }

            onProgress(SyncProgress("Fetching emails..."))
            val emails = fetchEmails(label, startDate, endDate)

            onProgress(SyncProgress("Initializing AI..."))
            val options = LlmInferenceOptions.builder()
                .setModelPath(modelFile.absolutePath)
                .setMaxTokens(1024)
                .build()

            LlmInference.createFromOptions(context, options).use { llmInference ->
                var added = 0
                var alreadyRecorded = 0
                emails.forEachIndexed { index, email ->
                    onProgress(
                        SyncProgress(
                            message = "Checking email ${index + 1}/${emails.size}...",
                            current = index + 1,
                            total = emails.size,
                            added = added
                        )
                    )
                    val transaction = read(llmInference, email) ?: return@forEachIndexed
                    if (save(email, transaction)) added++ else alreadyRecorded++
                }

                onProgress(
                    SyncProgress(
                        message = summary(emails.size, added, alreadyRecorded),
                        current = emails.size,
                        total = emails.size,
                        added = added
                    )
                )
                if (added > 0) enqueueWidgetUpdate(context)
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e("LazySync", "Lazy sync failed: ${e.javaClass.simpleName}")
            onProgress(SyncProgress("Error: ${e.localizedMessage}"))
            false
        }
    }

    private fun summary(checked: Int, added: Int, alreadyRecorded: Int): String = buildString {
        append("Checked $checked email${if (checked == 1) "" else "s"}, ")
        append("added $added transaction${if (added == 1) "" else "s"}.")
        // Otherwise "added 0" looks like the emails weren't understood.
        if (alreadyRecorded > 0) append(" $alreadyRecorded already recorded or deleted before.")
    }

    /** Pages arrive oldest first, so the first email past [endDate] ends it. */
    private suspend fun fetchEmails(
        label: String,
        startDate: Long,
        endDate: Long
    ): List<GmailMessage> {
        val emails = mutableListOf<GmailMessage>()
        var offset = 0
        while (true) {
            val page = GmailClient.fetch(context, label, startDate, offset)
            val messages = page.messages.orEmpty().filterNotNull()
            emails += messages.filter {
                it.id != null && it.date != null && it.date in startDate..endDate
            }
            val pastEnd = messages.any { (it.date ?: 0L) > endDate }
            if (page.has_more != true || messages.isEmpty() || pastEnd) return emails
            offset += messages.size
        }
    }

    private suspend fun read(llmInference: LlmInference, email: GmailMessage): Transaction? {
        val prefs = context.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val rules = ExtractionRulesRepository.current()
        val sender = EmailSync.senderName(email.sender.orEmpty())
        val result = EmailTransactionParser.parse(
            subject = email.subject.orEmpty(),
            body = email.body.orEmpty(),
            rules = rules.email,
            ignoreCardBills = prefs.getBoolean("ignore_cc_bills", false),
            cardBillPhrases = rules.creditCardBillPhrases,
            findMoney = MlKitMoneyFinder::find
        )

        val transaction = when (result) {
            is EmailTransactionParser.Result.Ignored -> return null

            is EmailTransactionParser.Result.Parsed -> {
                val payee = result.merchant ?: sender
                val category = TransactionText.categorize(payee)
                transaction(
                    email, payee, result.amount, result.text,
                    category = if (category != "Other") category else {
                        ask(llmInference, result.text)?.category ?: category
                    },
                    type = "email"
                )
            }

            is EmailTransactionParser.Result.Unreadable -> {
                // No rupee amount, so there's nothing to record.
                val amount = result.amount ?: return null
                val answer = ask(llmInference, result.text) ?: return null
                transaction(
                    email, result.merchant ?: sender, if (answer.isDebit) -amount else amount,
                    result.text, answer.category,
                    type = "AI"
                )
            }
        }
        val creditNotWanted = transaction.amount > 0 && prefs.getBoolean("track_only_debits", false)
        return transaction.takeUnless { creditNotWanted }
    }

    private fun transaction(
        email: GmailMessage,
        sender: String,
        amount: Double,
        text: String,
        category: String,
        type: String
    ) = Transaction(
        sender = sender,
        amount = amount,
        date = email.date!!,
        body = text,
        // Same identity EmailSync uses, so the two can't both record an email.
        bodyHash = email.id!!.hashCode(),
        category = category,
        status = "Cleared",
        type = type,
        syncStatus = "pending"
    )

    /** Returns false when the payment is already recorded, or was and got deleted. */
    private suspend fun save(email: GmailMessage, transaction: Transaction): Boolean {
        val localId = database.withTransaction {
            val known = database.processedEmailDao().countQueued(email.id!!) +
                database.transactionDao().checkDuplicate(
                    transaction.date,
                    transaction.amount,
                    transaction.bodyHash,
                    TransactionApproval.DEDUP_WINDOW_MS
                ) +
                database.transactionDao().countSmsMatches(
                    transaction.date,
                    transaction.amount,
                    SMS_MATCH_WINDOW_MS
                )
            if (known > 0) return@withTransaction null

            database.processedEmailDao().upsert(
                ProcessedEmail(
                    messageId = email.id,
                    outcome = ProcessedEmail.QUEUED,
                    receivedAt = transaction.date,
                    amount = transaction.amount
                )
            )
            database.transactionDao().insertAndReturnId(transaction)
        } ?: return false
        GoogleSheetsLogger.logAsync(context, transaction, localId)
        return true
    }

    private fun ask(llmInference: LlmInference, email: String): Answer? {
        val prompt = """
            <start_of_turn>user
            You classify bank emails. Did money ALREADY move in or out of the customer's account?

            Answer INVALID for OTPs, login alerts, bills or payments that are due, offers, and anything where no money has moved yet.
            Otherwise answer in this exact format:
            TYPE: (DEBIT if money went out, CREDIT if money came in)
            CATEGORY: (Dining, Transport, Groceries, Shopping, Bills, Entertainment, Health, or Other)

            Examples:
            Email: "Your A/c XX123 was charged Rs 1200.50 at Swiggy"
            Response: TYPE: DEBIT, CATEGORY: Dining

            Email: "Rs 350.00 is now in your A/c XX456. UPI Ref 12345"
            Response: TYPE: CREDIT, CATEGORY: Other

            Email: "Your card payment of Rs 900 is due tomorrow"
            Response: INVALID

            Email: "$email"<end_of_turn>
            <start_of_turn>model
        """.trimIndent()
        return parseAnswer(llmInference.generateResponse(prompt))
    }

    fun isModelDownloaded(): Boolean {
        return File(context.filesDir, MODEL_FILE_NAME).exists()
    }

    fun deleteModel(): Boolean {
        val file = File(context.filesDir, MODEL_FILE_NAME)
        return if (file.exists()) file.delete() else false
    }

    suspend fun downloadModelOnly(onProgress: (String) -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val modelFile = File(context.filesDir, MODEL_FILE_NAME)
                if (modelFile.exists()) {
                    onProgress("Model already downloaded")
                    return@withContext true
                }
                downloadModel(modelFile, onProgress)
                onProgress("Download complete!")
                true
            } catch (e: Exception) {
                onProgress("Error: ${e.localizedMessage}")
                false
            }
        }

    suspend fun repairModel(onProgress: (String) -> Unit): Boolean = withContext(Dispatchers.IO) {
        try {
            onProgress("Deleting old model...")
            deleteModel()
            downloadModelOnly(onProgress)
        } catch (e: Exception) {
            onProgress("Error: ${e.localizedMessage}")
            false
        }
    }

    private fun downloadModel(targetFile: File, onProgress: (String) -> Unit) {
        val statFs = android.os.StatFs(context.filesDir.absolutePath)
        val availableSpace = statFs.availableBlocksLong * statFs.blockSizeLong
        if (availableSpace < 2L * 1024 * 1024 * 1024) {
            throw Exception("Insufficient storage space. At least 2GB of free space is required to download the AI model.")
        }

        val tempFile = File(targetFile.parent, "${targetFile.name}.tmp")
        try {
            URL(MODEL_URL).openConnection().apply {
                connectTimeout = 15000
                readTimeout = 0 // 0 prevents timeout on large model downloads
            }.let { connection ->
                val totalBytes = connection.contentLengthLong
                connection.getInputStream().use { input ->
                    tempFile.outputStream().use { output ->
                        val buffer = ByteArray(8 * 1024)
                        var bytesRead: Int
                        var totalRead = 0L
                        var lastProgressUpdate = 0L

                        while (input.read(buffer).also { bytesRead = it } != -1) {
                            output.write(buffer, 0, bytesRead)
                            totalRead += bytesRead

                            val currentTime = System.currentTimeMillis()
                            if (currentTime - lastProgressUpdate > 500) { // Update every 500ms
                                val percent =
                                    if (totalBytes > 0) (totalRead * 100 / totalBytes) else -1
                                val progressMsg =
                                    if (percent >= 0) "Downloading: $percent%" else "Downloading..."
                                onProgress(progressMsg)
                                lastProgressUpdate = currentTime
                            }
                        }
                    }
                }
            }
            if (!tempFile.renameTo(targetFile)) {
                throw Exception("Failed to save model file")
            }
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }
}
