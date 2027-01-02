package com.myapp.expensetracker.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.myapp.expensetracker.DailyBudget
import com.myapp.expensetracker.enqueueWidgetUpdate
import java.util.concurrent.TimeUnit

/**
 * Refreshes the widgets when the day changes, since a new day brings a new
 * allowance with no transaction to trigger it.
 *
 * It only queues the refresh. The refresh then schedules the next midnight,
 * which would cancel this worker if it were still doing the work itself.
 */
class WidgetMidnightWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        enqueueWidgetUpdate(applicationContext)
        return Result.success()
    }

    companion object {
        private const val NAME = "widget_midnight"

        fun schedule(context: Context) {
            val now = System.currentTimeMillis()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                NAME,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<WidgetMidnightWorker>()
                    .setInitialDelay(DailyBudget.dayAt(now).end - now, TimeUnit.MILLISECONDS)
                    .build()
            )
        }
    }
}
