package app.orvix.securebackup

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/** Restores the user-enabled backup after device boot or app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        DeviceHeartbeatWorker.schedule(context) // heartbeat is independent from backup state
        val prefs = PrefsManager(context)
        if (!prefs.isRunning || !prefs.isConfigured() || prefs.activationToken.isBlank()) return

        // Schedule watchdog even if Android temporarily refuses the immediate service start.
        ServiceWatchdogWorker.schedule(context)
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, BackupForegroundService::class.java)
            )
        } catch (_: Exception) {
            // WorkManager will retry recovery when background-start restrictions permit it.
        }
    }
}
