package com.myapp.expensetracker.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.myapp.expensetracker.AiModel
import com.myapp.expensetracker.ModelFile
import com.myapp.expensetracker.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Downloads an [AiModel], picking up where it left off after an interruption. */
class ModelDownloadWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    sealed interface State {
        data object Idle : State
        data object Waiting : State
        data class Running(val percent: Int) : State
        data class Failed(val reason: String) : State
    }

    private class Unrecoverable(message: String) : Exception(message)

    private val model = AiModel.valueOf(inputData.getString(KEY_MODEL)!!)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            if (model.isInstalled(applicationContext)) return@withContext Result.success()
            // Android may refuse if the app has just left the screen. The
            // download still works without the notification.
            runCatching { setForeground(foregroundInfo(0)) }
            checkSpace()

            var done = 0L
            model.files.forEach { file ->
                download(file, done)
                done += file.bytes
            }
            Result.success()
        } catch (e: Unrecoverable) {
            failure(e.message!!)
        } catch (e: IOException) {
            if (runAttemptCount < MAX_RETRIES) Result.retry()
            else failure("The connection kept dropping. Try again to continue from here.")
        }
    }

    private fun failure(reason: String) = Result.failure(workDataOf(KEY_REASON to reason))

    private fun checkSpace() {
        val directory = AiModel.directory(applicationContext).apply { mkdirs() }
        val existing = directory.listFiles().orEmpty().sumOf { it.length() }
        val needed = model.bytes - existing.coerceAtMost(model.bytes) + SPARE_BYTES
        if (StatFs(directory.path).availableBytes < needed) {
            throw Unrecoverable("Not enough storage. Free up about ${needed / 1_000_000} MB.")
        }
    }

    private suspend fun download(file: ModelFile, doneBefore: Long) {
        val target = model.file(applicationContext, file.name)
        if (target.length() == file.bytes) return
        val partial = File(target.path + AiModel.PARTIAL)
        if (partial.length() > file.bytes) partial.delete()

        if (partial.length() < file.bytes) fetch(file, partial, doneBefore)

        if (partial.length() != file.bytes) throw IOException("Incomplete")
        if (sha256(partial) != file.sha256) {
            partial.delete()
            throw Unrecoverable("The downloaded file was damaged. Try again.")
        }
        if (!partial.renameTo(target)) throw Unrecoverable("Couldn't save the model.")
    }

    private suspend fun fetch(file: ModelFile, partial: File, doneBefore: Long) =
        withContext(Dispatchers.IO) {
            val connection = URL(file.url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                val have = partial.length()
                if (have > 0) connection.setRequestProperty("Range", "bytes=$have-")

                val code = connection.responseCode
                if (code in 400..499 && code != 408 && code != 429) {
                    partial.delete()
                    throw Unrecoverable("The model isn't available right now (error $code).")
                }
                if (code !in 200..299) throw IOException("HTTP $code")

                // 200 rather than 206 means the server is sending the whole file.
                val resuming = code == HttpURLConnection.HTTP_PARTIAL
                var written = if (resuming) have else 0L
                var lastPercent = -1
                connection.inputStream.use { input ->
                    FileOutputStream(partial, resuming).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            written += read
                            if (written > file.bytes) break
                            val percent = ((doneBefore + written) * 100 / model.bytes).toInt()
                            if (percent != lastPercent) {
                                lastPercent = percent
                                setProgress(workDataOf(KEY_PERCENT to percent))
                                notify(percent)
                            }
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
        }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private val notifications =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun notify(percent: Int) {
        // Throws without the notification permission on some phones.
        runCatching { notifications.notify(notificationId, notification(percent)) }
    }

    private val notificationId = NOTIFICATION_ID + model.ordinal

    private fun foregroundInfo(percent: Int): ForegroundInfo {
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Model downloads", NotificationManager.IMPORTANCE_LOW)
                .apply { setShowBadge(false) }
        )
        return ForegroundInfo(
            notificationId, notification(percent), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
    }

    private fun notification(percent: Int) =
        NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Downloading ${model.title}")
            .setContentText("$percent% of ${model.sizeLabel}")
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    companion object {
        private const val KEY_MODEL = "model"
        private const val KEY_PERCENT = "percent"
        private const val KEY_REASON = "reason"
        private const val CHANNEL = "model_downloads"
        private const val NOTIFICATION_ID = 4410
        private const val MAX_RETRIES = 5
        private const val SPARE_BYTES = 100_000_000L

        private fun workName(model: AiModel) = "model_download_${model.name}"

        fun start(context: Context, model: AiModel) {
            if (!model.isSupported) return
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                workName(model),
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<ModelDownloadWorker>()
                    .setInputData(workDataOf(KEY_MODEL to model.name))
                    .setConstraints(
                        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                    )
                    .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
                    .build()
            )
        }

        fun cancel(context: Context, model: AiModel) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(workName(model))
        }

        fun observe(context: Context, model: AiModel): Flow<State> =
            WorkManager.getInstance(context.applicationContext)
                .getWorkInfosForUniqueWorkFlow(workName(model))
                .map { infos ->
                    val info = infos.firstOrNull()
                    when (info?.state) {
                        WorkInfo.State.RUNNING ->
                            State.Running(info.progress.getInt(KEY_PERCENT, 0))

                        WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> State.Waiting

                        WorkInfo.State.FAILED -> State.Failed(
                            info.outputData.getString(KEY_REASON) ?: "Download failed."
                        )

                        else -> State.Idle
                    }
                }
    }
}
