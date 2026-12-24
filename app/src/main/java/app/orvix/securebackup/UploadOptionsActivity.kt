package app.orvix.securebackup

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import app.orvix.securebackup.databinding.ActivityUploadOptionsBinding

class UploadOptionsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityUploadOptionsBinding
    private lateinit var prefs: PrefsManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityUploadOptionsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = PrefsManager(this)

        binding.switchExistingFiles.isChecked = prefs.includeExistingFiles
        binding.switchExistingFiles.setOnCheckedChangeListener { _, enabled ->
            val wasEnabled = prefs.includeExistingFiles
            if (wasEnabled != enabled && prefs.mediaBaselineInitialized) {
                prefs.mediaBaselineId = if (enabled) 0L else prefs.highestKnownMediaId
            }
            prefs.includeExistingFiles = enabled
            Toast.makeText(this, if (enabled) "已启用现有文件上传" else "已停用现有文件上传", Toast.LENGTH_SHORT).show()
        }

        binding.switchNotificationLogs.isChecked = prefs.notificationLoggingEnabled
        binding.switchNotificationLogs.setOnCheckedChangeListener { _, enabled ->
            prefs.notificationLoggingEnabled = enabled
            Toast.makeText(this, if (enabled) "已启用通知日志上传" else "已停用通知日志上传", Toast.LENGTH_SHORT).show()
            if (enabled && !isNotificationListenerEnabled()) {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }
        binding.btnNotificationAccess.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
    }

    private fun isNotificationListenerEnabled(): Boolean {
        val enabled = android.provider.Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return enabled.contains(packageName)
    }
}
