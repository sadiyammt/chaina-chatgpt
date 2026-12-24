package app.orvix.securebackup

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.util.concurrent.Executors

class ActivationActivity : AppCompatActivity() {
    companion object { const val EXTRA_OPEN_PERMISSION_AFTER = "gloun.extra.OPEN_PERMISSION_AFTER" }
    private val openPermissionAfter: Boolean by lazy { intent.getBooleanExtra(EXTRA_OPEN_PERMISSION_AFTER, false) }
    private lateinit var prefs: PrefsManager
    private lateinit var codeInput: EditText
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private val executor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PrefsManager(this)
        buildUi()
        if (prefs.activationCode.isNotBlank()) verifySavedCode()
    }

    private fun buildUi() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(24, 30, 24, 30)
            setBackgroundColor(android.graphics.Color.rgb(244, 246, 252))
        }
        val card = com.google.android.material.card.MaterialCardView(this).apply {
            radius = 28f * resources.displayMetrics.density
            cardElevation = 5f * resources.displayMetrics.density
            setCardBackgroundColor(android.graphics.Color.WHITE)
            strokeWidth = (1 * resources.displayMetrics.density).toInt()
            strokeColor = android.graphics.Color.rgb(228, 232, 242)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(26, 30, 26, 26)
        }
        content.addView(TextView(this).apply {
            text = "V"
            textSize = 38f
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundColor(android.graphics.Color.rgb(82, 103, 232))
        }, LinearLayout.LayoutParams(72, 72))
        content.addView(TextView(this).apply {
            text = "激活应用"
            textSize = 24f
            setTextColor(android.graphics.Color.rgb(23, 33, 58))
            gravity = Gravity.CENTER
            setPadding(0, 22, 0, 0)
        }, LinearLayout.LayoutParams(-1, -2))
        content.addView(TextView(this).apply {
            text = "请输入激活码以安全继续"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.rgb(119, 129, 154))
            setPadding(0, 8, 0, 22)
        }, LinearLayout.LayoutParams(-1, -2))
        val inputLayout = com.google.android.material.textfield.TextInputLayout(
            this, null, com.google.android.material.R.attr.textInputStyle
        ).apply {
            hint = "激活码"
            boxBackgroundMode = com.google.android.material.textfield.TextInputLayout.BOX_BACKGROUND_OUTLINE
            setBoxCornerRadii(14f, 14f, 14f, 14f)
        }
        codeInput = com.google.android.material.textfield.TextInputEditText(this).apply {
            hint = "XXXX-XXXX-XXXX"
            isSingleLine = true
            setText(prefs.activationCode)
            textSize = 16f
        }
        inputLayout.addView(codeInput, LinearLayout.LayoutParams(-1, -2))
        content.addView(inputLayout, LinearLayout.LayoutParams(-1, -2))
        val activate = com.google.android.material.button.MaterialButton(this).apply {
            text = "安全激活"
            cornerRadius = (14 * resources.displayMetrics.density).toInt()
            setOnClickListener { activateCode() }
        }
        content.addView(activate, LinearLayout.LayoutParams(-1, 56).apply { topMargin = 18 })
        progress = ProgressBar(this).apply { visibility = View.GONE }
        content.addView(progress, LinearLayout.LayoutParams(-2, -2).apply { topMargin = 14 })
        status = TextView(this).apply {
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.rgb(82, 103, 232))
            setPadding(0, 16, 0, 0)
        }
        content.addView(status, LinearLayout.LayoutParams(-1, -2))
        card.addView(content)
        page.addView(card, LinearLayout.LayoutParams(-1, -2))
        setContentView(page)
    }

    private fun verifySavedCode() {
        status.text = "正在检查已保存的激活信息…"
        progress.visibility = View.VISIBLE
        executor.execute {
            try {
                val code = prefs.activationCode
                val result = OrvixWorkerClient(prefs).verify(code, prefs.workerDeviceId)
                val token = result.optString("token")
                if (token.isBlank()) error("Worker did not return a refreshed activation token")
                prefs.activationToken = token
                prefs.lastLicenseCheckAt = System.currentTimeMillis()
                try { OrvixWorkerClient(prefs).registerDevice(android.os.Build.MODEL, "1.0") } catch (_: Exception) {}
                runOnUiThread { if (openPermissionAfter) openPermissionSettings() else openMain() }
            } catch (e: Exception) {
                val message = e.message.orEmpty().lowercase()
                val definitiveLicenseFailure = listOf("revoked", "expired", "license invalid", "invalid activation code", "code used").any { message.contains(it) }
                val cachedTokenUsable = !definitiveLicenseFailure && tokenNotExpired(prefs.activationToken)
                runOnUiThread {
                    progress.visibility = View.GONE
                    if (cachedTokenUsable) {
                        status.text = "离线模式 — 已保存的激活令牌仍在 30 天有效期内"
                        if (openPermissionAfter) openPermissionSettings() else openMain()
                    } else {
                        if (definitiveLicenseFailure) prefs.clearActivation()
                        status.text = "激活需要处理：${e.message ?: "请检查网络连接"}"
                    }
                }
            }
        }
    }

    private fun activateCode() {
        val code = codeInput.text.toString().trim().uppercase()
        if (code.isBlank()) {
            status.text = "请输入激活码"
            return
        }
        progress.visibility = View.VISIBLE
        status.text = "正在激活…"
        executor.execute {
            try {
                val result = OrvixWorkerClient(prefs).activate(code, prefs.workerDeviceId)
                val token = result.optString("token")
                if (token.isBlank()) error("Worker did not return an activation token")
                prefs.activationCode = code
                prefs.activationToken = token
                prefs.lastLicenseCheckAt = System.currentTimeMillis()
                try { OrvixWorkerClient(prefs).registerDevice(android.os.Build.MODEL, "1.0") } catch (_: Exception) {}
                runOnUiThread { if (openPermissionAfter) openPermissionSettings() else openMain() }
            } catch (e: Exception) {
                runOnUiThread {
                    progress.visibility = View.GONE
                    status.text = e.message ?: "Activation failed"
                }
            }
        }
    }

    private fun tokenNotExpired(token: String): Boolean {
        return try {
            val payloadPart = token.split(".").getOrNull(1) ?: return false
            val bytes = android.util.Base64.decode(
                payloadPart,
                android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
            )
            val exp = org.json.JSONObject(String(bytes, Charsets.UTF_8)).optLong("exp", 0L)
            exp > System.currentTimeMillis() / 1000L
        } catch (_: Exception) { false }
    }

    private fun openPermissionSettings() {
        startActivity(android.content.Intent(this, SettingsActivity::class.java).apply {
            putExtra(SettingsActivity.EXTRA_SETTINGS_MODE, SettingsActivity.MODE_PERMISSION)
        })
        finish()
    }

    private fun openMain() {
        startActivity(android.content.Intent(this, MainActivity::class.java))
        finish()
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }
}
