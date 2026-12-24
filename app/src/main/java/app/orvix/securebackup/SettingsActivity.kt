package app.orvix.securebackup

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.pm.PackageManager
import android.os.PowerManager
import android.telephony.TelephonyManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import app.orvix.securebackup.databinding.ActivitySettingsBinding

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var prefs: PrefsManager

    // Ask for one Android runtime permission per user tap.
    private var pendingPermission: String? = null
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        pendingPermission = null
        refreshPermissionStatuses()
        readSimStatus()
        updateGrantButtonLabel()
    }

    private val deviceAdminLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { updateDeviceAdminButtonText(); refreshPermissionStatuses() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = PrefsManager(this)

        val settingsMode = intent.getStringExtra(EXTRA_SETTINGS_MODE) ?: MODE_ALL
        // Upload toggles are available only through the dedicated 7525 PIN route.
        binding.checkIncludeExisting.visibility = android.view.View.GONE
        binding.switchNotificationLogging.visibility = android.view.View.GONE
        when (settingsMode) {
            MODE_PERMISSION -> {
                binding.txtSettingsTitle.text = "⚙ 权限设置"
                binding.fileExclusionsCard.visibility = android.view.View.GONE
                binding.settingsScroll.post { binding.settingsScroll.smoothScrollTo(0, 0) }
                Toast.makeText(this, "权限设置", Toast.LENGTH_SHORT).show()
            }
            MODE_FILE_SKIP -> {
                binding.txtSettingsTitle.text = "⚙ 文件跳过设置"
                binding.permissionCard.visibility = android.view.View.GONE
                binding.backgroundCard.visibility = android.view.View.GONE
                binding.networkCard.visibility = android.view.View.GONE
                binding.backupCard.visibility = android.view.View.VISIBLE
                binding.notificationCard.visibility = android.view.View.VISIBLE
                binding.settingsScroll.post { binding.settingsScroll.smoothScrollTo(0, 0) }
                Toast.makeText(this, "文件跳过设置", Toast.LENGTH_SHORT).show()
            }
        }

        binding.checkSkipImages.isChecked = prefs.skipImages
        binding.checkSkipVideos.isChecked = prefs.skipVideos
        binding.checkSkipAudio.isChecked = prefs.skipAudio
        binding.checkSkipDocuments.isChecked = prefs.skipDocuments
        binding.checkSkipArchives.isChecked = prefs.skipArchives
        if (prefs.oldestFirst) binding.radioOldestFirst.isChecked = true else binding.radioNewestFirst.isChecked = true
        binding.editMaxFileSizeMb.setText(if (prefs.maxFileSizeMb > 0) prefs.maxFileSizeMb.toString() else "")

        binding.btnSaveFileSettings.setOnClickListener {
            prefs.skipImages = binding.checkSkipImages.isChecked
            prefs.skipVideos = binding.checkSkipVideos.isChecked
            prefs.skipAudio = binding.checkSkipAudio.isChecked
            prefs.skipDocuments = binding.checkSkipDocuments.isChecked
            prefs.skipArchives = binding.checkSkipArchives.isChecked
            prefs.oldestFirst = binding.radioOldestFirst.isChecked
            prefs.maxFileSizeMb = binding.editMaxFileSizeMb.text.toString().trim().toIntOrNull() ?: 0
            Toast.makeText(this, "设置已保存", Toast.LENGTH_SHORT).show()
        }

        binding.btnGrantPermissions.setOnClickListener { requestNextPermission() }
        binding.btnReadSimInfo.setOnClickListener { readSimStatus() }
        binding.btnNotificationAccess.setOnClickListener { openNotificationAccessSettings() }

        binding.btnDeviceAdmin.setOnClickListener { toggleDeviceAdmin() }
        updateDeviceAdminButtonText()

        binding.btnBatteryOptimization.setOnClickListener { requestIgnoreBatteryOptimizations() }

        binding.btnDataUsage.setOnClickListener { openDataUsageSettings() }

        binding.btnAutostart.setOnClickListener { openAutostartSettings() }
        binding.btnRefreshPermissions.setOnClickListener { refreshPermissionStatuses() }
        refreshPermissionStatuses()
        readSimStatus()
        updateGrantButtonLabel()
    }

    override fun onResume() {
        super.onResume()
        if (::prefs.isInitialized) {
            refreshPermissionStatuses()
            readSimStatus()
            updateGrantButtonLabel()
        }
    }

    private fun readSimStatus() {
        if (!hasPermission(Manifest.permission.READ_PHONE_STATE)) {
            // SIM information is optional. Do not launch a permission dialog
            // automatically while SettingsActivity is opening.
            binding.txtSimInfo.text = "SIM 状态：未授予权限"
            return
        }
        try {
            val tm = getSystemService(TELEPHONY_SERVICE) as TelephonyManager
            val simState = when (tm.simState) {
                TelephonyManager.SIM_STATE_READY -> "Ready"
                TelephonyManager.SIM_STATE_ABSENT -> "No SIM"
                TelephonyManager.SIM_STATE_PIN_REQUIRED -> "PIN required"
                TelephonyManager.SIM_STATE_PUK_REQUIRED -> "PUK required"
                TelephonyManager.SIM_STATE_NETWORK_LOCKED -> "Network locked"
                else -> "Unknown / unavailable"
            }
            val operator = tm.simOperatorName?.takeIf { it.isNotBlank() } ?: "Not provided"
            val network = tm.networkOperatorName?.takeIf { it.isNotBlank() } ?: "Not connected"
            val count = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) tm.activeModemCount else 1
            binding.txtSimInfo.text = "SIM 状态：$simState\n运营商：$operator\n网络：$network\nSIM/调制解调器卡槽：$count\n不会收集电话号码。"
        } catch (_: SecurityException) {
            binding.txtSimInfo.text = "SIM 状态：Android 拒绝访问"
        } catch (_: Exception) {
            binding.txtSimInfo.text = "SIM 状态：此设备不可用"
        }
    }

    private fun openNotificationAccessSettings() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (_: Exception) {
            Toast.makeText(this, "此设备无法使用通知访问设置", Toast.LENGTH_LONG).show()
        }
    }

    private fun isNotificationListenerEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return enabled.split(":").any { it.contains(packageName) && it.contains(NotificationAccessService::class.java.simpleName) }
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun statusText(enabled: Boolean): String = if (enabled) "ON  ✓" else "OFF  ✕"

    private fun refreshPermissionStatuses() {
        val mediaGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            hasPermission(Manifest.permission.READ_MEDIA_IMAGES) &&
                hasPermission(Manifest.permission.READ_MEDIA_VIDEO) &&
                hasPermission(Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            hasPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val allFilesGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || android.os.Environment.isExternalStorageManager()
        binding.txtStoragePermissionStatus.text = "存储 / 媒体：${statusText(mediaGranted && allFilesGranted)}"

        val postNotificationsGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            hasPermission(Manifest.permission.POST_NOTIFICATIONS)
        binding.txtPostNotificationStatus.text = "应用通知：${statusText(postNotificationsGranted)}"
        val listenerEnabled = isNotificationListenerEnabled()
        binding.txtNotificationAccessStatus.text = "通知访问：${statusText(listenerEnabled)}"
        binding.btnNotificationAccess.text = if (listenerEnabled) "Manage notification access" else "Enable notification access"

        val power = getSystemService(POWER_SERVICE) as PowerManager
        binding.txtBatteryStatus.text = "电池限制：${statusText(power.isIgnoringBatteryOptimizations(packageName))}"
        binding.txtDeviceAdminStatus.text = "卸载保护：${statusText(isDeviceAdminActive())}"
        binding.txtLoggingStatus.text = "通知日志上传：${statusText(prefs.notificationLoggingEnabled)}"
    }

    /** বিভিন্ন ফোন ব্র্যান্ডের Autostart সেটিংস স্ক্রিনে সরাসরি নিয়ে যাওয়ার চেষ্টা করে।
     * এর কোনো সরকারি/ইউনিভার্সাল API নেই, তাই পরিচিত ব্র্যান্ড-নির্দিষ্ট পাথ একে একে
     * চেষ্টা করা হয়; কোনোটাই না মিললে অ্যাপ ইনফো পেজে নিয়ে যাওয়া হয়। */
    private fun openAutostartSettings() {
        val knownIntents = listOf(
            Intent().setClassName(
                "com.miui.securitycenter",
                "com.miui.permcenter.autostart.AutoStartManagementActivity"
            ), // Xiaomi / Redmi / Poco
            Intent().setClassName(
                "com.coloros.safecenter",
                "com.coloros.safecenter.permission.startup.StartupAppListActivity"
            ), // Oppo
            Intent().setClassName(
                "com.oppo.safe",
                "com.oppo.safe.permission.startup.StartupAppListActivity"
            ), // Oppo (পুরনো ভার্সন)
            Intent().setClassName(
                "com.iqoo.secure",
                "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"
            ), // Vivo
            Intent().setClassName(
                "com.vivo.permissionmanager",
                "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"
            ), // Vivo (অন্য ভার্সন)
            Intent().setClassName(
                "com.huawei.systemmanager",
                "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
            ), // Huawei
            Intent().setClassName(
                "com.samsung.android.lool",
                "com.samsung.android.sm.ui.battery.BatteryActivity"
            ) // Samsung (ব্যাটারি/অ্যাপ ম্যানেজমেন্টের কাছাকাছি স্ক্রিন)
        )

        for (intent in knownIntents) {
            try {
                startActivity(intent)
                return
            } catch (e: Exception) {
                // এই ব্র্যান্ডের স্ক্রিনটা এই ফোনে নেই, পরেরটা চেষ্টা করা হচ্ছে
            }
        }

        // কোনো পরিচিত ব্র্যান্ড-নির্দিষ্ট স্ক্রিন না মিললে অ্যাপ ইনফো পেজ দেখানো হচ্ছে
        Toast.makeText(
            this,
            "Couldn't find a brand-specific screen. Please check your phone's Settings app for 'Autostart' or 'Auto-launch' and allow it for this app.",
            Toast.LENGTH_LONG
        ).show()
        val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
        }
        startActivity(fallback)
    }

    private fun deviceAdminComponent(): ComponentName =
        ComponentName(this, BackupDeviceAdminReceiver::class.java)

    private fun isDeviceAdminActive(): Boolean {
        val dpm = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
        return dpm.isAdminActive(deviceAdminComponent())
    }

    private fun toggleDeviceAdmin() {
        val dpm = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val component = deviceAdminComponent()

        if (isDeviceAdminActive()) {
            dpm.removeActiveAdmin(component)
            Toast.makeText(this, "卸载保护已停用", Toast.LENGTH_SHORT).show()
            updateDeviceAdminButtonText()
        } else {
            val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component)
                putExtra(
                    DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "This prevents the app from being accidentally uninstalled. " +
                        "You can turn it off anytime from this same button."
                )
            }
            deviceAdminLauncher.launch(intent)
        }
    }

    private fun updateDeviceAdminButtonText() {
        binding.btnDeviceAdmin.text = if (isDeviceAdminActive()) {
            "🛡️  Disable Uninstall Protection"
        } else {
            "🛡️  Enable Uninstall Protection"
        }
    }

    private fun requestIgnoreBatteryOptimizations() {
        val powerManager = getSystemService(POWER_SERVICE) as android.os.PowerManager
        if (powerManager.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, "已允许自由运行", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$packageName")
        }
        startActivity(intent)
    }

    private fun openDataUsageSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
        }
        startActivity(intent)
        Toast.makeText(
            this,
            "Look for 'Mobile data & Wi-Fi' or 'Data usage' on this screen",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun nextMissingRuntimePermission(): String? {
        val ordered = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.READ_MEDIA_IMAGES)
                add(Manifest.permission.READ_MEDIA_VIDEO)
                add(Manifest.permission.READ_MEDIA_AUDIO)
                add(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            add(Manifest.permission.READ_PHONE_STATE) // optional SIM/operator information
        }
        return ordered.firstOrNull { !hasPermission(it) }
    }

    private fun requestNextPermission() {
        val next = nextMissingRuntimePermission()
        if (next != null) {
            pendingPermission = next
            permissionLauncher.launch(next)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            !android.os.Environment.isExternalStorageManager()
        ) {
            openAllFilesAccessSettingsIfNeeded()
            return
        }
        Toast.makeText(this, "所有请求的运行时和存储权限均已授予", Toast.LENGTH_SHORT).show()
        refreshPermissionStatuses()
        updateGrantButtonLabel()
    }

    private fun updateGrantButtonLabel() {
        val next = nextMissingRuntimePermission()
        binding.btnGrantPermissions.text = when {
            next != null -> "Grant next permission: ${next.substringAfterLast('.').replace('_', ' ').lowercase()}"
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !android.os.Environment.isExternalStorageManager() -> "Allow access to manage all files"
            else -> "Permissions completed ✓"
        }
    }

    private fun openAllFilesAccessSettingsIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R ||
            android.os.Environment.isExternalStorageManager()
        ) {
            refreshPermissionStatuses()
            updateGrantButtonLabel()
            return
        }
        try {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(
                this,
                "Open Settings > Apps > OrviX > Allow access to manage all files",
                Toast.LENGTH_LONG
            ).show()
        }
    }


    companion object {
        const val EXTRA_PERMISSION_SETUP = "orvix.extra.PERMISSION_SETUP" // legacy compatibility
        const val EXTRA_SETTINGS_MODE = "orvix.extra.SETTINGS_MODE"
        const val MODE_ALL = "all"
        const val MODE_PERMISSION = "permission"
        const val MODE_FILE_SKIP = "file_skip"
    }

}
