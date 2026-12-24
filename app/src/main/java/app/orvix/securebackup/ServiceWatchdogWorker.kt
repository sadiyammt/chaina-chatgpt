package app.orvix.securebackup

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Best-effort watchdog. Android/OEM battery management can still defer or stop work. */
class ServiceWatchdogWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    companion object {
        const val WORK_NAME = "orvix_backup_watchdog"
        private val STALE_THRESHOLD_MS = TimeUnit.MINUTES.toMillis(5)

        fun schedule(context: Context) {
            val wm = WorkManager.getInstance(context)
            val periodic = PeriodicWorkRequestBuilder<ServiceWatchdogWorker>(15, TimeUnit.MINUTES)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag(WORK_NAME)
                .build()
            // UPDATE refreshes the definition after app upgrades instead of retaining old work.
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, periodic)

            val immediate = OneTimeWorkRequestBuilder<ServiceWatchdogWorker>()
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag("${WORK_NAME}_startup")
                .build()
            wm.enqueueUniqueWork("${WORK_NAME}_startup", ExistingWorkPolicy.REPLACE, immediate)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
            WorkManager.getInstance(context).cancelUniqueWork("${WORK_NAME}_startup")
        }
    }

    override fun doWork(): Result {
        val prefs = PrefsManager(applicationContext)
        if (!prefs.isRunning) return Result.success()
        if (!prefs.isConfigured() || prefs.activationToken.isBlank() || prefs.activationCode.isBlank()) {
            return Result.success()
        }

        val now = System.currentTimeMillis()
        val heartbeat = prefs.lastHeartbeat
        // A future timestamp can happen after a clock correction; don't start duplicate services.
        if (heartbeat > now || (heartbeat > 0L && now - heartbeat <= STALE_THRESHOLD_MS)) {
            return Result.success()
        }

        return try {
            ContextCompat.startForegroundService(
                applicationContext,
                Intent(applicationContext, BackupForegroundService::class.java)
            )
            Result.success()
        } catch (_: SecurityException) {
            Result.retry()
        } catch (_: IllegalStateException) {
            Result.retry()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
