package com.myapp.expensetracker

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Scans older bank emails, from before email tracking was turned on.
 *
 * The same rules as regular checks decide the amount and whether money went in or
 * out. Emails where that isn't clear are listed for the user, never guessed:
 * these transactions are saved without asking. [PaymentAssistant] only fills in
 * categories, and only if it's downloaded.
 */
class LazySyncManager(private val context: Context) {
    private val database = AppDatabase.getDatabase(context)

    data class SyncProgress(
        val message: String,
        val current: Int = 0,
        val total: Int = 0,
        val added: Int = 0
    )

    companion object {
        /** An email and the SMS about the same payment can be minutes apart. */
        private const val SMS_MATCH_WINDOW_MS = 15 * 60 * 1000L
    }

    suspend fun syncEmails(
        startDate: Long,
        endDate: Long,
        onProgress: suspend (SyncProgress) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val label = EmailSource.current(context).label
            if (label.isBlank()) throw GmailException("Choose a Gmail label first.")

            onProgress(SyncProgress("Fetching emails..."))
            val emails = fetchEmails(label, startDate, endDate)

            var added = 0
            var alreadyRecorded = 0
            var unclear = 0
            val assistant = lazy { PaymentAssistant.open(context) }
            try {
                emails.forEachIndexed { index, email ->
                    onProgress(
                        SyncProgress(
                            message = "Checking email ${index + 1}/${emails.size}...",
                            current = index + 1,
                            total = emails.size,
                            added = added
                        )
                    )
                    when (val found = read(email)) {
                        Found.Nothing -> Unit
                        is Found.Unclear -> if (listUnclear(email, found.reason)) unclear++
                        is Found.Payment -> {
                            val saved = save(email, found) { categorized(it, assistant) }
                            if (saved) added++ else alreadyRecorded++
                        }
                    }
                }
            } finally {
                if (assistant.isInitialized()) assistant.value?.close()
            }

            onProgress(
                SyncProgress(
                    message = summary(emails.size, added, alreadyRecorded, unclear),
                    current = emails.size,
                    total = emails.size,
                    added = added
                )
            )
            if (added > 0) enqueueWidgetUpdate(context)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e("LazySync", "Lazy sync failed: ${e.javaClass.simpleName}")
            onProgress(SyncProgress("Error: ${e.localizedMessage}"))
            false
        }
    }

    private fun summary(checked: Int, added: Int, alreadyRecorded: Int, unclear: Int): String = buildString {
        append("Checked $checked email${if (checked == 1) "" else "s"}, ")
        append("added $added transaction${if (added == 1) "" else "s"}.")
        // Otherwise "added 0" looks like the emails weren't understood.
        if (alreadyRecorded > 0) append(" $alreadyRecorded already recorded or deleted before.")
        if (unclear > 0) append(" $unclear couldn't be read: see Transaction Source in Settings.")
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

    private sealed interface Found {
        data object Nothing : Found
        data class Unclear(val reason: String) : Found
        data class Payment(val transaction: Transaction, val reference: String?) : Found
    }

    private suspend fun read(email: GmailMessage): Found {
        val prefs = context.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val rules = ExtractionRulesRepository.current()
        val result = EmailTransactionParser.parse(
            subject = email.subject.orEmpty(),
            body = email.body.orEmpty(),
            rules = rules.email,
            ignoreCardBills = prefs.getBoolean("ignore_cc_bills", false),
            cardBillPhrases = rules.creditCardBillPhrases,
            findMoney = MlKitMoneyFinder::find
        )
        return when (result) {
            is EmailTransactionParser.Result.Ignored -> Found.Nothing

            // Without an amount it most likely isn't a transaction at all.
            is EmailTransactionParser.Result.Unreadable ->
                if (result.amount != null) Found.Unclear(result.reason) else Found.Nothing

            is EmailTransactionParser.Result.Parsed -> {
                if (result.amount > 0 && prefs.getBoolean("track_only_debits", false)) {
                    return Found.Nothing
                }
                val payee = result.merchant ?: EmailSync.senderName(email.sender.orEmpty())
                Found.Payment(
                    transaction(
                        email, payee, result.amount, result.text,
                        category = TransactionText.categorize(payee),
                        type = "email"
                    ),
                    result.reference
                )
            }
        }
    }

    private fun categorized(
        transaction: Transaction, assistant: Lazy<PaymentAssistant?>
    ): Transaction {
        if (transaction.category != "Other") return transaction
        val category = assistant.value?.category(transaction.sender) ?: return transaction
        return transaction.copy(category = category)
    }

    /** Adds it to "Emails we couldn't read". False if it has been dealt with before. */
    private suspend fun listUnclear(email: GmailMessage, reason: String): Boolean {
        val dao = database.processedEmailDao()
        if (dao.countSettled(email.id!!) > 0) return false
        dao.upsert(
            ProcessedEmail(
                messageId = email.id,
                outcome = ProcessedEmail.UNREADABLE,
                receivedAt = email.date!!,
                sender = EmailSync.senderName(email.sender.orEmpty()),
                subject = email.subject.orEmpty(),
                reason = reason
            )
        )
        return true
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

    /**
     * Returns false when the payment is already recorded, or was and got deleted.
     * [finish] runs only for new payments, as it can be slow.
     */
    private suspend fun save(
        email: GmailMessage,
        found: Found.Payment,
        finish: (Transaction) -> Transaction
    ): Boolean {
        if (isRecorded(email, found)) return false
        val transaction = finish(found.transaction)
        val localId = database.withTransaction {
            // Again: a regular check may have recorded it in the meantime.
            if (isRecorded(email, found)) return@withTransaction null
            database.processedEmailDao().upsert(
                ProcessedEmail(
                    messageId = email.id!!,
                    outcome = ProcessedEmail.QUEUED,
                    receivedAt = transaction.date,
                    amount = transaction.amount,
                    reference = found.reference
                )
            )
            database.transactionDao().insertAndReturnId(transaction)
        } ?: return false
        GoogleSheetsLogger.logAsync(context, transaction, localId)
        return true
    }

    private suspend fun isRecorded(email: GmailMessage, found: Found.Payment): Boolean {
        val transaction = found.transaction
        val dao = database.transactionDao()
        return database.processedEmailDao().countQueued(email.id!!) > 0 ||
            dao.checkDuplicate(
                transaction.date,
                transaction.amount,
                transaction.bodyHash,
                TransactionApproval.DEDUP_WINDOW_MS
            ) > 0 ||
            dao.countSmsMatches(transaction.date, transaction.amount, SMS_MATCH_WINDOW_MS) > 0 ||
            (found.reference != null &&
                dao.countWithReference(found.reference, transaction.amount) > 0)
    }
}
