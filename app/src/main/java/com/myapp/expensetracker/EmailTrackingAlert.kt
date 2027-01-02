package com.myapp.expensetracker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat

/**
 * Warns when email checks keep failing. Nothing else records transactions
 * automatically, so a silent failure means spending goes missing.
 */
object EmailTrackingAlert {

    private const val CHANNEL_ID = "email_tracking_problems"

    /** Not a multiple of 4, which transaction notifications use. */
    private const val NOTIFICATION_ID = 4405

    private const val MIN_FAILURES = 3

    /** So tapping sync a few times during a brief outage doesn't set it off. */
    private const val MIN_FAILING_MS = 60 * 60 * 1000L
    private const val REPEAT_MS = 24 * 60 * 60 * 1000L

    /** [alertedAt] is 0 if this run of failures hasn't been reported yet. */
    internal fun isDue(failures: Int, failingSince: Long, alertedAt: Long, now: Long): Boolean =
        failures >= MIN_FAILURES &&
                now - failingSince >= MIN_FAILING_MS &&
                (alertedAt == 0L || now - alertedAt >= REPEAT_MS)

    fun show(context: Context, reason: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Email Tracking Problems",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Tells you when bank emails can't be checked" }
        )
        val openApp = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent(context, MainActivity::class.java)
                .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = "$reason See Settings → Email Tracking."
        manager.notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("New transactions aren't being added")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(openApp)
                .setAutoCancel(true)
                .build()
        )
    }

    fun clear(context: Context) =
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
}
