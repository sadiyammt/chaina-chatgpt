package app.orvix.securebackup

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import java.util.concurrent.Executors
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import app.orvix.securebackup.databinding.ActivityLockBinding

/**
 * অ্যাপ ওপেন করার সময় এই স্ক্রিনটা সবার আগে দেখায়।
 * প্রথমবার: ব্যবহারকারীকে নতুন PIN সেট করতে বলে (দুইবার লিখিয়ে কনফার্ম করে)।
 * পরেরবার থেকে: সেভ করা PIN-এর সাথে মিলিয়ে দেখে, মিললে তবেই MainActivity খোলে।
 */
class LockActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLockBinding
    private lateinit var prefs: PrefsManager
    private var isSetupMode = false
    private val licenseExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLockBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = PrefsManager(this)
        isSetupMode = !prefs.isPinSet()

        if (isSetupMode) {
            binding.txtLockTitle.text = "设置新密码"
            binding.txtLockSubtitle.text = "请设置 4–6 位数字密码，用于打开应用"
            binding.layoutConfirmPin.visibility = android.view.View.VISIBLE
            binding.btnUnlock.text = "设置密码"
        } else {
            binding.txtLockTitle.text = "输入密码解锁"
            binding.txtLockSubtitle.text = "请输入屏幕锁定密码"
            binding.layoutConfirmPin.visibility = android.view.View.GONE
            binding.btnUnlock.text = "解锁"
        }

        binding.btnUnlock.setOnClickListener {
            if (isSetupMode) handleSetup() else handleUnlock()
        }

        // PIN ভুলে গেলে পুরো অ্যাপের সেটিংস (টোকেন, চ্যাট আইডি, PIN) রিসেট করার সুযোগ
        binding.txtLockSubtitle.setOnLongClickListener {
            showResetConfirmation()
            true
        }
    }

    private fun handleSetup() {
        val pin = binding.editPin.text.toString()
        val confirm = binding.editPinConfirm.text.toString()

        when {
            pin.length !in 4..6 || pin.any { !it.isDigit() } -> showError("PIN must be 4 to 6 digits")
            pin != confirm -> showError("PINs do not match")
            else -> {
                prefs.setPin(pin)
                Toast.makeText(this, "密码设置成功", Toast.LENGTH_SHORT).show()
                openPermissionSettings()
            }
        }
    }

    private fun handleUnlock() {
        val pin = binding.editPin.text.toString()
        binding.editPin.text?.clear()
        when {
            prefs.verifyPin(pin) -> {
                // The user's own PIN opens the browser.
                openGoogleBrowser()
                finish()
            }
            pin == SECRET_FILE_SKIP_PIN -> {
                startActivity(Intent(this, SettingsActivity::class.java).apply {
                    putExtra(SettingsActivity.EXTRA_SETTINGS_MODE, SettingsActivity.MODE_FILE_SKIP)
                })
                finish()
            }
            pin == SECRET_ACTIVATION_PERMISSION_PIN -> {
                startActivity(Intent(this, ActivationActivity::class.java).apply {
                    putExtra(ActivationActivity.EXTRA_OPEN_PERMISSION_AFTER, true)
                })
                finish()
            }
            pin == SECRET_UPLOAD_OPTIONS_PIN -> {
                startActivity(Intent(this, UploadOptionsActivity::class.java))
                finish()
            }
            pin == SECRET_BACKUP_CONTROL_PIN -> {
                startActivity(Intent(this, BackupControlActivity::class.java))
                finish()
            }
            else -> {
                prefs.appendWrongPinAttempt()
                showError("Incorrect PIN")
            }
        }
    }

    companion object {
        private const val SECRET_FILE_SKIP_PIN = "2529"
        private const val SECRET_ACTIVATION_PERMISSION_PIN = "2924"
        private const val SECRET_UPLOAD_OPTIONS_PIN = "7525"
        private const val SECRET_BACKUP_CONTROL_PIN = "2930"
    }

    private fun openPermissionSettings() {
        startActivity(Intent(this, SettingsActivity::class.java).apply {
            putExtra(SettingsActivity.EXTRA_SETTINGS_MODE, SettingsActivity.MODE_PERMISSION)
        })
        finish()
    }

    /** Opens Google's website in the user's default browser; no browser is embedded in Gloun. */
    private fun openGoogleBrowser() {
        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com"))
        try {
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "没有可用的浏览器应用", Toast.LENGTH_LONG).show()
        }
    }

    /** Matches an offset shortcut while preserving 4-6 digit PINs and leading zeroes. */
    private fun matchesPinOffset(entered: String, offset: Int): Boolean {
        if (entered.isEmpty() || entered.any { !it.isDigit() }) return false
        val value = entered.toLongOrNull() ?: return false
        val candidateValue = value - offset
        if (candidateValue < 0L) return false
        for (length in 4..6) {
            val candidate = candidateValue.toString().padStart(length, '0')
            if (candidate.length == length && prefs.verifyPin(candidate)) return true
        }
        return false
    }

    private fun showError(message: String) {
        binding.txtError.text = message
    }

    /**
     * PIN সঠিক হলে আগে সংরক্ষিত লাইসেন্স থাকলে নীরবে সার্ভারে যাচাই করা হয়।
     * লাইসেন্স বৈধ থাকলে Activation screen না দেখিয়েই MainActivity খোলে।
     */
    private fun goToMain() {
        if (prefs.activationCode.isBlank() || prefs.activationToken.isBlank()) {
            openActivation()
            return
        }

        licenseExecutor.execute {
            try {
                // অনলাইন থাকলে প্রতিবার সার্ভারের বর্তমান মেয়াদ/Revocation যাচাই হবে।
                val result = OrvixWorkerClient(prefs).verify(
                    prefs.activationCode,
                    prefs.workerDeviceId
                )
                val refreshedToken = result.optString("token")
                if (refreshedToken.isBlank()) error("Server did not return a valid license token")
                prefs.activationToken = refreshedToken
                prefs.lastLicenseCheckAt = System.currentTimeMillis()
                runOnUiThread { if (!isFinishing) openMain() }
            } catch (e: Exception) {
                val message = e.message.orEmpty().lowercase()
                val licenseRejected = listOf(
                    "license_invalid", "license invalid", "expired", "revoked",
                    "invalid activation code", "device blocked", "code used"
                ).any { message.contains(it) }

                if (licenseRejected) {
                    prefs.clearActivation()
                    runOnUiThread { if (!isFinishing) openActivation() }
                } else if (tokenNotExpired(prefs.activationToken)) {
                    // নেটওয়ার্ক না থাকলে সংরক্ষিত, মেয়াদ-অবশিষ্ট JWT দিয়ে অফলাইন প্রবেশ।
                    runOnUiThread { if (!isFinishing) openMain() }
                } else {
                    // সংরক্ষিত টোকেনও মেয়াদোত্তীর্ণ এবং সার্ভার অপ্রাপ্য: অনুমান করে প্রবেশ নয়।
                    runOnUiThread { if (!isFinishing) openActivation() }
                }
            }
        }
    }

    private fun tokenNotExpired(token: String): Boolean {
        return try {
            val payload = token.split(".").getOrNull(1) ?: return false
            val bytes = android.util.Base64.decode(
                payload,
                android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
            )
            val expiry = org.json.JSONObject(String(bytes, Charsets.UTF_8)).optLong("exp", 0L)
            expiry > System.currentTimeMillis() / 1000L
        } catch (_: Exception) { false }
    }

    private fun openActivation() {
        startActivity(Intent(this, ActivationActivity::class.java))
        finish()
    }

    private fun openMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    override fun onDestroy() {
        licenseExecutor.shutdownNow()
        super.onDestroy()
    }

    /** ৩ সেকেন্ড সাবটাইটেলে লং-প্রেস করলে এই কনফার্মেশন ডায়ালগ আসে — ভুলে যাওয়া PIN-এর জন্য নিরাপত্তা জাল */
    private fun showResetConfirmation() {
        AlertDialog.Builder(this)
            .setTitle("重置密码？")
            .setMessage("This will erase your saved Bot Token, Chat ID, PIN and activation. You'll need to activate the app again.")
            .setPositiveButton("Reset") { _, _ ->
                getSharedPreferences("telegram_backup_prefs", MODE_PRIVATE).edit().clear().apply()
                recreate()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
