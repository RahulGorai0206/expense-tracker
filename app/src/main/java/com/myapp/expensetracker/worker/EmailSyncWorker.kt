package com.myapp.expensetracker.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.myapp.expensetracker.EmailSync
import com.myapp.expensetracker.TransactionSourceStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.concurrent.TimeUnit

class EmailSyncWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    // Failures are recorded for Settings and covered by the next check, so
    // there's nothing for WorkManager to retry.
    override suspend fun doWork(): Result {
        EmailSync.run(applicationContext)
        return Result.success()
    }

    companion object {
        private const val PERIODIC = "email_sync_periodic"
        private const val NOW = "email_sync_now"
        private const val INTERVAL_MINUTES = 30L

        private val online = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        /** Does nothing in SMS mode. Safe to call on every launch. */
        fun ensureScheduled(context: Context) {
            if (!TransactionSourceStore.isEmail(context)) return
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                PERIODIC,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<EmailSyncWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES)
                    .setConstraints(online)
                    .build()
            )
        }

        fun syncNow(context: Context) {
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                NOW,
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<EmailSyncWorker>().setConstraints(online).build()
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context.applicationContext).apply {
                cancelUniqueWork(PERIODIC)
                cancelUniqueWork(NOW)
            }
        }

        /** True while "Sync now" is waiting or running. */
        fun isSyncingNow(context: Context): Flow<Boolean> =
            WorkManager.getInstance(context.applicationContext)
                .getWorkInfosForUniqueWorkFlow(NOW)
                .map { infos -> infos.any { !it.state.isFinished } }
    }
}
