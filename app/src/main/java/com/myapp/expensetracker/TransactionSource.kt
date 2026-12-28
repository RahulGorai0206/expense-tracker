package com.myapp.expensetracker

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.myapp.expensetracker.worker.EmailSyncWorker
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Where automatic transactions come from. Exactly one is active at a time. */
enum class TransactionSource(val id: String) {
    SMS("sms"),
    EMAIL("email");

    companion object {
        fun fromId(id: String?): TransactionSource = entries.firstOrNull { it.id == id } ?: SMS
    }
}

data class EmailSourceState(
    val source: TransactionSource = TransactionSource.SMS,
    val label: String = "",
    /** Emails from before this moment are never read. */
    val startedAt: Long = 0L,
    /** When the last complete check began; 0 if there hasn't been one. */
    val lastCheckedAt: Long = 0L,
    val lastFound: Int = 0,
    val lastError: String? = null
)

object TransactionSourceStore {

    const val KEY_SOURCE = "transaction_source"
    const val KEY_LABEL = "email_label"
    private const val KEY_STARTED_AT = "email_started_at"
    private const val KEY_CHECKED_AT = "email_last_checked_at"
    private const val KEY_FOUND = "email_last_found"
    private const val KEY_ERROR = "email_last_error"

    /**
     * How far each check reaches back past the previous one, for emails that
     * arrived or were labelled late.
     */
    private const val OVERLAP_MS = 24 * 60 * 60 * 1000L

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    fun current(context: Context): EmailSourceState = prefs(context).let {
        EmailSourceState(
            source = TransactionSource.fromId(it.getString(KEY_SOURCE, null)),
            label = it.getString(KEY_LABEL, "").orEmpty(),
            startedAt = it.getLong(KEY_STARTED_AT, 0L),
            lastCheckedAt = it.getLong(KEY_CHECKED_AT, 0L),
            lastFound = it.getInt(KEY_FOUND, 0),
            lastError = it.getString(KEY_ERROR, null)
        )
    }

    /** Every SMS detection path checks this before doing anything. */
    fun isEmail(context: Context): Boolean = current(context).source == TransactionSource.EMAIL

    fun observe(context: Context): Flow<EmailSourceState> = callbackFlow {
        val prefs = prefs(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            trySend(current(context))
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(current(context))
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    /**
     * Switches to reading emails under [label], starting now. Already doing
     * exactly that is left alone: "Sync Now" re-applies the backed-up settings
     * every time, and moving the start forward then would skip emails.
     */
    fun useEmail(context: Context, label: String) {
        val now = current(context)
        if (now.source != TransactionSource.EMAIL || now.label != label) {
            // Written before the service is stopped: it restarts itself unless
            // it can already see that SMS is off.
            prefs(context).edit(commit = true) {
                putString(KEY_SOURCE, TransactionSource.EMAIL.id)
                putString(KEY_LABEL, label)
                putLong(KEY_STARTED_AT, System.currentTimeMillis())
                remove(KEY_CHECKED_AT)
                remove(KEY_FOUND)
                remove(KEY_ERROR)
            }
            SmsMonitorService.stop(context)
        }
        EmailSyncWorker.ensureScheduled(context)
    }

    fun useSms(context: Context) {
        if (!isEmail(context)) return
        prefs(context).edit(commit = true) {
            putString(KEY_SOURCE, TransactionSource.SMS.id)
            remove(KEY_ERROR)
            // Start from the newest SMS, not from where monitoring left off.
            remove(SmsMonitorService.PREF_LAST_SMS_ID)
        }
        EmailSyncWorker.cancel(context)
        if (SmsMonitorService.isEnabled(context)) SmsMonitorService.start(context)
    }

    fun recordSuccess(context: Context, checkStartedAt: Long, found: Int) =
        prefs(context).edit {
            putLong(KEY_CHECKED_AT, checkStartedAt)
            putInt(KEY_FOUND, found)
            remove(KEY_ERROR)
        }

    /** The last-checked time stays put, so the next check covers this one's gap. */
    fun recordFailure(context: Context, message: String) =
        prefs(context).edit { putString(KEY_ERROR, message) }

    internal fun fetchSince(state: EmailSourceState): Long =
        maxOf(state.startedAt, state.lastCheckedAt - OVERLAP_MS)
}
