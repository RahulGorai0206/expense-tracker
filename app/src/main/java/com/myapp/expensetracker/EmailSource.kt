package com.myapp.expensetracker

import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.myapp.expensetracker.worker.EmailSyncWorker
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

data class EmailSourceState(
    /** Blank while email tracking is off. */
    val label: String = "",
    /** The regular check never reads emails from before this moment. */
    val startedAt: Long = 0L,
    /** When the last complete check began; 0 if there hasn't been one. */
    val lastCheckedAt: Long = 0L,
    val lastFound: Int = 0,
    val lastError: String? = null
) {
    val isOn: Boolean get() = label.isNotBlank()
}

/** Which Gmail label transactions are read from, and how the last check went. */
object EmailSource {

    const val KEY_LABEL = "email_label"
    private const val KEY_STARTED_AT = "email_started_at"
    private const val KEY_CHECKED_AT = "email_last_checked_at"
    private const val KEY_FOUND = "email_last_found"
    private const val KEY_ERROR = "email_last_error"
    private const val KEY_FAILURES = "email_failures"
    private const val KEY_FAILING_SINCE = "email_failing_since"
    private const val KEY_ALERTED_AT = "email_alerted_at"

    /**
     * How far each check reaches back past the previous one, for emails that
     * arrived or were labelled late.
     */
    private const val OVERLAP_MS = 24 * 60 * 60 * 1000L

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    fun current(context: Context): EmailSourceState = prefs(context).let {
        EmailSourceState(
            label = it.getString(KEY_LABEL, "").orEmpty(),
            startedAt = it.getLong(KEY_STARTED_AT, 0L),
            lastCheckedAt = it.getLong(KEY_CHECKED_AT, 0L),
            lastFound = it.getInt(KEY_FOUND, 0),
            lastError = it.getString(KEY_ERROR, null)
        )
    }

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
     * Reads emails under [label], starting now. Already doing exactly that is
     * left alone: "Sync Now" re-applies the backed-up settings every time, and
     * moving the start forward then would skip emails.
     */
    fun start(context: Context, label: String) {
        if (current(context).label != label) {
            prefs(context).edit(commit = true) {
                clearProgress()
                putString(KEY_LABEL, label)
                putLong(KEY_STARTED_AT, System.currentTimeMillis())
            }
        }
        EmailSyncWorker.ensureScheduled(context)
    }

    fun stop(context: Context) {
        prefs(context).edit(commit = true) {
            clearProgress()
            remove(KEY_LABEL)
        }
        EmailSyncWorker.cancel(context)
        EmailTrackingAlert.clear(context)
    }

    private fun SharedPreferences.Editor.clearProgress() {
        remove(KEY_STARTED_AT)
        remove(KEY_CHECKED_AT)
        remove(KEY_FOUND)
        clearFailures()
    }

    private fun SharedPreferences.Editor.clearFailures() {
        remove(KEY_ERROR)
        remove(KEY_FAILURES)
        remove(KEY_FAILING_SINCE)
        remove(KEY_ALERTED_AT)
    }

    fun recordSuccess(context: Context, checkStartedAt: Long, found: Int) {
        prefs(context).edit {
            putLong(KEY_CHECKED_AT, checkStartedAt)
            putInt(KEY_FOUND, found)
            clearFailures()
        }
        EmailTrackingAlert.clear(context)
    }

    /** The last-checked time stays put, so the next check covers this one's gap. */
    fun recordFailure(context: Context, message: String) {
        val prefs = prefs(context)
        val now = System.currentTimeMillis()
        val failures = prefs.getInt(KEY_FAILURES, 0) + 1
        val failingSince = prefs.getLong(KEY_FAILING_SINCE, now)
        val alertDue = EmailTrackingAlert.isDue(
            failures, failingSince, prefs.getLong(KEY_ALERTED_AT, 0L), now
        )
        prefs.edit {
            putString(KEY_ERROR, message)
            putInt(KEY_FAILURES, failures)
            putLong(KEY_FAILING_SINCE, failingSince)
            if (alertDue) putLong(KEY_ALERTED_AT, now)
        }
        if (alertDue) EmailTrackingAlert.show(context, message)
    }

    internal fun fetchSince(state: EmailSourceState): Long =
        maxOf(state.startedAt, state.lastCheckedAt - OVERLAP_MS)

    /** Clears what versions that read SMS left behind. */
    fun removeSmsLeftovers(context: Context) {
        val prefs = prefs(context)
        // A label kept from before switching back to SMS would resume from its
        // old start date and bring in everything SMS has recorded since.
        if (prefs.getString("transaction_source", null) == "sms") stop(context)
        prefs.edit {
            remove("transaction_source")
            remove("background_monitoring")
            remove("last_processed_sms_id")
        }
        context.getSystemService(NotificationManager::class.java)
            .deleteNotificationChannel("sms_monitor_channel")
    }
}
