package com.myapp.expensetracker

import android.annotation.SuppressLint
import android.content.Context
import android.os.Parcelable
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Intercepts notifications from messaging apps (Google Messages, Samsung Messages, etc.)
 * to detect bank transaction messages delivered via RCS or other non-SMS protocols.
 *
 * This is the ONLY reliable way to catch RCS transactions because Google Messages
 * stores RCS data in its own private database — not in the system Telephony provider.
 *
 * Detection chain (layered fallbacks):
 *   1. TransactionNotificationListener (this) — catches RCS, WhatsApp, any notification
 *   2. SmsReceiver (broadcast) — catches standard SMS instantly
 *   3. ContentObserver in SmsMonitorService — catches SMS/RCS written to system DB
 *   4. LazySyncManager — historical scan of system SMS database
 */
class TransactionNotificationListener : NotificationListenerService() {

    private val scope = CoroutineScope(Dispatchers.IO)
    private val extractor = TransactionExtractor()

    companion object {
        private const val TAG = "TxnNotifListener"

        // Messaging apps whose notifications we inspect for transactions
        private val MESSAGING_PACKAGES = setOf(
            "com.google.android.apps.messaging",   // Google Messages (RCS + SMS)
            "com.samsung.android.messaging",        // Samsung Messages
            "com.android.mms",                      // AOSP Messaging
            "com.jio.myjio",                        // Jio messaging
            "org.thoughtcrime.securesms",            // Signal
        )
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (TransactionSourceStore.isEmail(this)) return

        // Skip group summary notifications to avoid processing concatenated history/summaries
        if (sbn.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY != 0) {
            return
        }

        val packageName = sbn.packageName
        val defaultSmsPackage = Telephony.Sms.getDefaultSmsPackage(this)

        if (packageName != defaultSmsPackage && packageName !in MESSAGING_PACKAGES) return

        val extras = sbn.notification?.extras ?: return

        // Try to extract from MessagingStyle first (modern RCS/Messaging apps)
        var messageBody: String? = null
        var messageTimestamp: Long? = null

        val messages =
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelableArray(NotificationCompat.EXTRA_MESSAGES, Parcelable::class.java)
            } else {
                @Suppress("DEPRECATION")
                extras.getParcelableArray(NotificationCompat.EXTRA_MESSAGES)
            }

        if (messages != null && messages.isNotEmpty()) {
            val lastMessage = messages.last() as? android.os.Bundle
            if (lastMessage != null) {
                messageBody = lastMessage.getCharSequence("text")?.toString()
                // Each message in MessagingStyle has its own timestamp
                val time = lastMessage.getLong("time")
                if (time > 0) messageTimestamp = time
            }
        }

        // Fallback for older/standard Notification styles
        if (messageBody == null) {
            val bigText = extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT)?.toString()
            val text = extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString()
            messageBody = bigText ?: text
        }
        
        if (messageBody == null) return

        // Extract sender from notification title
        val title = extras.getCharSequence("android.title")?.toString() ?: "Unknown"

        Log.d(TAG, "Notification from $packageName | title: $title | body: ${messageBody.take(80)}...")

        // Quick pre-filter: skip if it doesn't look like a bank transaction at all
        val lower = messageBody.lowercase()
        val hasCurrency = lower.contains("rs.") || lower.contains("rs ") || lower.contains("inr") || lower.contains("₹")
        val hasTransactionWord = lower.contains("debited") || lower.contains("credited") ||
            lower.contains("spent") || lower.contains("withdrawn") || lower.contains("transferred") ||
            lower.contains("payment") || lower.contains("a/c") || lower.contains("acct") ||
            lower.contains("upi") || lower.contains("txn") || lower.contains("deposited")
        if (!hasCurrency || !hasTransactionWord) return

        // Cross-layer dedup: skip if already processed by SmsReceiver or ContentObserver
        if (TransactionDedup.isDuplicate(messageBody)) {
            Log.d(TAG, "Skipping — already processed by another detection layer")
            return
        }

        Log.d(TAG, "Potential transaction detected via notification — processing")

        scope.launch {
            // Look up the system SMS database to get the carrier-assigned timestamp.
            // This ensures all detection layers use the same timestamp for dedup.
            val smsTimestamp = lookupSmsTimestamp(messageBody)
            
            // Priority: 1. System SMS DB, 2. MessagingStyle 'time', 3. Notification 'when', 4. Current time
            val timestamp = smsTimestamp ?: messageTimestamp ?: sbn.notification.`when`.takeIf { it > 0 } ?: System.currentTimeMillis()
            
            if (smsTimestamp != null) {
                Log.d(TAG, "Found system SMS timestamp: $smsTimestamp")
            } else if (messageTimestamp != null) {
                Log.d(TAG, "Using MessagingStyle timestamp: $messageTimestamp")
            } else {
                Log.d(TAG, "SMS not found in system DB, using notification/current time: $timestamp")
            }
            processTransactionMessage(messageBody, title, timestamp)
        }
    }

    /**
     * Queries the system SMS database to find a message matching the given body text
     * and returns its carrier-assigned timestamp. This ensures all detection layers
     * (notification, broadcast, content observer, lazy sync) use the exact same timestamp.
     *
     * Returns null if the message isn't in the SMS database (e.g., RCS-only messages
     * stored in Google Messages' private database).
     */
    @SuppressLint("MissingPermission")
    private fun lookupSmsTimestamp(body: String): Long? {
        try {
            // Search for the most recent SMS with matching body text
            val cursor = contentResolver.query(
                android.provider.Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(android.provider.Telephony.Sms.DATE),
                "${android.provider.Telephony.Sms.BODY} = ?",
                arrayOf(body),
                "${android.provider.Telephony.Sms._ID} DESC LIMIT 1"
            )
            cursor?.use {
                if (it.moveToFirst()) {
                    return it.getLong(it.getColumnIndexOrThrow(android.provider.Telephony.Sms.DATE))
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error looking up SMS timestamp: ${e.message}")
        }
        return null
    }

    @SuppressLint("MissingPermission")
    private suspend fun processTransactionMessage(body: String, sender: String, timestamp: Long) {
        try {
            val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
            val ignoreCcBills = prefs.getBoolean("ignore_cc_bills", false)

            if (ignoreCcBills && extractor.isCreditCardBill(body)) {
                Log.d(TAG, "Skipping CC Bill as per settings")
                return
            }

            val transaction = extractor.extractTransaction(body, sender, timestamp) ?: return

            // Check track-only-debits preference
            val trackOnlyDebits = prefs.getBoolean("track_only_debits", false)
            if (trackOnlyDebits && transaction.amount >= 0) {
                Log.d(TAG, "Ignoring non-debit transaction as per settings")
                return
            }

            // DB-level dedup: check by system timestamp + amount
            val db = AppDatabase.getDatabase(this)
            val existsInDb =
                db.transactionDao()
                    .checkDuplicate(
                        transaction.date,
                        transaction.amount,
                        transaction.bodyHash,
                        TransactionDedup.DB_DEDUP_WINDOW_MS
                    )
            if (existsInDb > 0) {
                Log.d(TAG, "Skipping — transaction already exists in DB (date+amount match)")
                return
            }

            // Capture location
            val fusedLocationClient = LocationServices.getFusedLocationProviderClient(this@TransactionNotificationListener)
            val location = try {
                withTimeoutOrNull(5000) {
                    val lastLoc = fusedLocationClient.lastLocation.await()
                    if (lastLoc == null || (System.currentTimeMillis() - lastLoc.time) > 5 * 60 * 1000) {
                        fusedLocationClient.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null).await()
                    } else {
                        lastLoc
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Location capture failed: ${e.message}")
                null
            }

            val withLocation = transaction.copy(
                latitude = location?.latitude,
                longitude = location?.longitude
            )

            TransactionApproval.requestApproval(
                this@TransactionNotificationListener,
                withLocation
            )
            Log.d(
                TAG,
                "Transaction notification shown for \u20B9${"%,.2f".format(transaction.amount)} from $sender"
            )

        } catch (e: Exception) {
            Log.e(TAG, "Error processing notification message", e)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        // No action needed
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }
}
