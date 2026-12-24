package app.orvix.securebackup

import android.content.Context
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Server presence heartbeat; deliberately independent from Backup isRunning. */
class DeviceHeartbeatWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    companion object {
        private const val UNIQUE = "orvix_device_presence_heartbeat"
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<DeviceHeartbeatWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE, ExistingPeriodicWorkPolicy.UPDATE, request
            )
        }
    }

    override fun doWork(): Result {
        val prefs = PrefsManager(applicationContext)
        if (prefs.activationToken.isBlank()) return Result.success()
        return try {
            val version = try { applicationContext.packageManager.getPackageInfo(applicationContext.packageName, 0).versionName ?: "unknown" } catch (_: Exception) { "unknown" }
            val name = listOf(Build.MANUFACTURER, Build.MODEL).filter { it.isNotBlank() }.joinToString(" ").take(100)
            val api = OrvixWorkerClient(prefs)
            api.registerDevice(name, version)
            api.heartbeat()
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
