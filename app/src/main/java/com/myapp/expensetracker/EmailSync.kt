package com.myapp.expensetracker

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Fetches new bank emails and sends each transaction in them for approval. */
object EmailSync {

    private const val TAG = "EmailSync"
    private const val KEEP_PROCESSED_MS = 90L * 24 * 60 * 60 * 1000

    /** The scheduled check and "Sync now" share this, so they can't overlap. */
    private val lock = Mutex()

    suspend fun run(context: Context) = lock.withLock {
        val appContext = context.applicationContext
        val state = TransactionSourceStore.current(appContext)
        if (state.source != TransactionSource.EMAIL || state.label.isBlank()) return@withLock

        val checkStartedAt = System.currentTimeMillis()
        try {
            val found = fetchAll(appContext, state)
            if (!stillCurrent(appContext, state)) return@withLock
            TransactionSourceStore.recordSuccess(appContext, checkStartedAt, found)
            AppDatabase.getDatabase(appContext).processedEmailDao()
                .deleteOlderThan(checkStartedAt - KEEP_PROCESSED_MS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Email check failed: ${e.javaClass.simpleName}")
            if (stillCurrent(appContext, state)) {
                TransactionSourceStore.recordFailure(
                    appContext,
                    (e as? GmailException)?.message ?: "Unexpected error: ${e.javaClass.simpleName}"
                )
            }
        }
    }

    /** False once the user has switched source or label during a check. */
    private fun stillCurrent(context: Context, state: EmailSourceState): Boolean {
        val now = TransactionSourceStore.current(context)
        return now.source == state.source && now.label == state.label &&
                now.startedAt == state.startedAt
    }

    private suspend fun fetchAll(context: Context, state: EmailSourceState): Int {
        val rules = ExtractionRulesRepository.current()
        val emailRules = rules.email
            ?: throw GmailException("The detection rules don't cover emails. Update them in Settings.")

        val since = TransactionSourceStore.fetchSince(state)
        var offset = 0
        var found = 0
        while (true) {
            val page = GmailClient.fetch(context, state.label, since, offset)
            val messages = page.messages.orEmpty().filterNotNull()
            for (message in messages) {
                if (!stillCurrent(context, state)) return found
                if (process(context, message, rules, emailRules, state.startedAt)) found++
            }
            if (page.has_more != true || messages.isEmpty()) return found
            offset += messages.size
        }
    }

    /** Returns true if the email produced a transaction to approve. */
    private suspend fun process(
        context: Context,
        message: GmailMessage,
        rules: ExtractionRules,
        emailRules: EmailRules,
        startedAt: Long
    ): Boolean {
        val id = message.id ?: return false
        val date = message.date ?: return false
        if (date < startedAt) return false

        val dao = AppDatabase.getDatabase(context).processedEmailDao()
        if (dao.countSettled(id) > 0) return false

        val prefs = context.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val result = EmailTransactionParser.parse(
            subject = message.subject.orEmpty(),
            body = message.body.orEmpty(),
            rules = emailRules,
            ignoreCardBills = prefs.getBoolean("ignore_cc_bills", false),
            cardBillPhrases = rules.creditCardBillPhrases
        )
        val senderName = senderName(message.sender.orEmpty())
        val ignored = ProcessedEmail(id, ProcessedEmail.IGNORED, date)

        when (result) {
            is EmailTransactionParser.Result.Ignored -> dao.upsert(ignored)

            is EmailTransactionParser.Result.Unreadable -> dao.upsert(
                ProcessedEmail(
                    messageId = id,
                    outcome = ProcessedEmail.UNREADABLE,
                    receivedAt = date,
                    sender = senderName,
                    subject = message.subject.orEmpty(),
                    reason = result.reason
                )
            )

            is EmailTransactionParser.Result.Parsed -> {
                val creditNotWanted =
                    result.amount > 0 && prefs.getBoolean("track_only_debits", false)
                val alreadyReported = result.reference != null &&
                        dao.countSamePayment(result.reference, result.amount) > 0
                if (creditNotWanted || alreadyReported) {
                    dao.upsert(ignored)
                    return false
                }

                val sender = result.merchant ?: senderName
                return TransactionApproval.requestEmailApproval(
                    context,
                    Transaction(
                        sender = sender,
                        amount = result.amount,
                        date = date,
                        body = result.text,
                        // Identifies the email itself: two payments can have
                        // identical wording, but never the same message id.
                        bodyHash = id.hashCode(),
                        // Merchant only. A whole email mentions enough things
                        // ("mobile banking", "business") to match any category.
                        category = TransactionExtractor().categorize(sender.lowercase()),
                        type = "email"
                    ),
                    ProcessedEmail(
                        messageId = id,
                        outcome = ProcessedEmail.QUEUED,
                        receivedAt = date,
                        amount = result.amount,
                        reference = result.reference
                    )
                )
            }
        }
        return false
    }

    /** "HDFC Bank InstaAlerts <alerts@hdfcbank.net>" → "HDFC Bank InstaAlerts". */
    internal fun senderName(from: String): String =
        from.substringBefore('<').trim().trim('"').trim()
            .ifBlank { from.trim().trim('<', '>') }
            .ifBlank { "Bank email" }
}
