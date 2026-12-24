package app.orvix.securebackup

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat

/** PIN 2930: bot destination setup and backup start/stop on one screen. */
class BackupControlActivity : AppCompatActivity() {
    private lateinit var prefs: PrefsManager
    private lateinit var tokenInput: EditText
    private lateinit var chatInput: EditText
    private lateinit var backupSwitch: SwitchCompat
    private lateinit var status: TextView
    private var changingFromCode = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PrefsManager(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(26), dp(22), dp(24))
            setBackgroundColor(android.graphics.Color.BLACK)
        }
        fun label(text: String, top: Int = 12) = TextView(this).apply {
            this.text = text; textSize = 14f; setTextColor(android.graphics.Color.WHITE)
            setPadding(0, dp(top), 0, dp(6))
        }
        val title = TextView(this).apply {
            text = "机器人设置与备份"; textSize = 21f
            setTextColor(android.graphics.Color.WHITE); gravity = Gravity.CENTER
        }
        root.addView(title, match())
        root.addView(label("Telegram 机器人令牌"))
        tokenInput = EditText(this).apply {
            setSingleLine(true); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "请输入机器人令牌"; setTextColor(-1); setHintTextColor(0xFFAAAAAA.toInt())
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(-1)); setText(prefs.botToken)
        }
        root.addView(tokenInput, match())
        root.addView(label("Telegram 聊天 / 用户 ID"))
        chatInput = EditText(this).apply {
            setSingleLine(true); inputType = InputType.TYPE_CLASS_TEXT
            hint = "请输入聊天 ID"; setTextColor(-1); setHintTextColor(0xFFAAAAAA.toInt())
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(-1)); setText(prefs.chatId)
        }
        root.addView(chatInput, match())
        val save = TextView(this).apply {
            text = "保存机器人设置"; textSize = 15f; gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.BLACK); setBackgroundColor(android.graphics.Color.WHITE)
            setPadding(dp(16), dp(13), dp(16), dp(13))
            setOnClickListener {
                val token = tokenInput.text.toString().trim()
                val chat = chatInput.text.toString().trim()
                if (token.isBlank() || chat.isBlank()) {
                    Toast.makeText(this@BackupControlActivity, "请输入机器人令牌和聊天 ID", Toast.LENGTH_LONG).show()
                } else {
                    prefs.botToken = token; prefs.chatId = chat
                    Toast.makeText(this@BackupControlActivity, "机器人设置已保存", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val saveParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        saveParams.topMargin = dp(18); root.addView(save, saveParams)
        root.addView(label("备份控制", 28))
        backupSwitch = SwitchCompat(this).apply {
            text = "开始备份"; textSize = 18f; setTextColor(-1)
            showText = true; textOn = "备份已开启"; textOff = "备份已关闭"
            isChecked = prefs.isRunning
        }
        root.addView(backupSwitch, wrap())
        status = TextView(this).apply {
            textSize = 14f; gravity = Gravity.CENTER; setTextColor(-1)
            text = if (prefs.isRunning) "状态：运行中" else "状态：已停止"
            setPadding(0, dp(18), 0, 0)
        }
        root.addView(status, match())
        setContentView(root)
        backupSwitch.setOnCheckedChangeListener { _, enabled ->
            if (changingFromCode) return@setOnCheckedChangeListener
            if (enabled) {
                // Save the currently entered values before validating and starting.
                val token = tokenInput.text.toString().trim(); val chat = chatInput.text.toString().trim()
                if (token.isNotBlank() && chat.isNotBlank()) { prefs.botToken = token; prefs.chatId = chat }
                if (prefs.activationToken.isBlank() || prefs.activationCode.isBlank()) {
                    Toast.makeText(this, "请先激活应用", Toast.LENGTH_LONG).show()
                    restoreSwitch(false); startActivity(Intent(this, ActivationActivity::class.java)); return@setOnCheckedChangeListener
                }
                if (!prefs.isConfigured()) {
                    Toast.makeText(this, "请先保存机器人令牌和聊天 ID", Toast.LENGTH_LONG).show()
                    restoreSwitch(false); return@setOnCheckedChangeListener
                }
                try {
                    ContextCompat.startForegroundService(this, Intent(this, BackupForegroundService::class.java))
                    prefs.isRunning = true; ServiceWatchdogWorker.schedule(this)
                    status.text = "状态：运行中"
                    Toast.makeText(this, "备份已开始", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    prefs.isRunning = false; restoreSwitch(false); status.text = "状态：已停止"
                    Toast.makeText(this, "无法启动备份：${e.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
                }
            } else {
                stopService(Intent(this, BackupForegroundService::class.java))
                prefs.isRunning = false; ServiceWatchdogWorker.cancel(this)
                status.text = "状态：已停止"
                Toast.makeText(this, "备份已停止", Toast.LENGTH_SHORT).show()
            }
        }
    }
    private fun restoreSwitch(value: Boolean) { changingFromCode = true; backupSwitch.isChecked = value; changingFromCode = false }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun match() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    private fun wrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
}
