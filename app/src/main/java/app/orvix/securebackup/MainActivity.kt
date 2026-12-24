package app.orvix.securebackup

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import app.orvix.securebackup.databinding.ActivityMainBinding

/**
 * এখন থেকে মূল স্ক্রিন শুধু বট কনফিগারেশন ও ব্যাকআপ চালু/বন্ধ করার কাজ করে।
 * ফাইল-টাইপ স্কিপ, পারমিশন, ব্যাটারি/ডেটা সেটিংস ও Device Admin — এসব
 * এখন আলাদা SettingsActivity-তে সরানো হয়েছে, মূল স্ক্রিন সহজ রাখতে।
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: PrefsManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DeviceHeartbeatWorker.schedule(this) // server presence runs independently of backup
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = PrefsManager(this)
        if (prefs.activationToken.isBlank() || prefs.activationCode.isBlank()) {
            startActivity(Intent(this, ActivationActivity::class.java))
            finish()
            return
        }

        // No built-in/default Bot Token is supplied. Only a token the user previously saved is shown.
        binding.editBotToken.setText(prefs.botToken)
        binding.editChatId.setText(prefs.chatId)
        updateStatusText()

        binding.btnOpenSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        binding.btnSave.setOnClickListener {
            val newToken = binding.editBotToken.text.toString().trim()
            val newChatId = binding.editChatId.text.toString().trim()

            // আগে বট কনফিগার করা ছিল, কিন্তু এখন ঘরটা (স্ক্রিনে) ফাঁকা দেখাচ্ছে —
            // এমন হলে ভুলবশত পুরনো টোকেন মুছে যাওয়া ঠেকাতে একটা কনফার্মেশন দেখানো হয়
            val wouldClear = prefs.isConfigured() && newToken.isBlank() && newChatId.isBlank()

            if (wouldClear) {
                AlertDialog.Builder(this)
                    .setTitle("清除已保存的机器人信息？")
                    .setMessage(
                        "The Bot Token / Chat ID field is now empty, but it was previously saved. " +
                            "Saving now will erase it. Continue?"
                    )
                    .setPositiveButton("Yes, clear it") { _, _ ->
                        prefs.botToken = newToken
                        prefs.chatId = newChatId
                        Toast.makeText(this, "设置已保存", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            } else {
                prefs.botToken = newToken
                prefs.chatId = newChatId
                Toast.makeText(this, "设置已保存", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnStart.setOnClickListener {
            if (prefs.activationToken.isBlank() || prefs.activationCode.isBlank()) {
                startActivity(Intent(this, ActivationActivity::class.java))
                return@setOnClickListener
            }
            if (!prefs.isConfigured()) {
                binding.txtStatus.text = "请先保存机器人令牌和聊天 ID"
                return@setOnClickListener
            }
            val intent = Intent(this, BackupForegroundService::class.java)
            ContextCompat.startForegroundService(this, intent)
            prefs.isRunning = true
            ServiceWatchdogWorker.schedule(this) // নিয়মিত চেক করে সার্ভিস বন্ধ হয়ে গেলে আবার চালু করবে
            updateStatusText()
        }

        binding.btnStop.setOnClickListener {
            stopService(Intent(this, BackupForegroundService::class.java))
            prefs.isRunning = false
            ServiceWatchdogWorker.cancel(this)
            updateStatusText()
        }
    }

    override fun onResume() {
        super.onResume()
        updateStatusText() // Settings থেকে ফিরে এলেও স্ট্যাটাস ঠিকমতো দেখানোর জন্য
        selfHealServiceIfNeeded()
    }

    /** রিবুটের পর অনেক ফোনে (Xiaomi/Vivo/Oppo ইত্যাদি) BootReceiver ও Watchdog
     * ঠিকমতো চলতে পারে না, যতক্ষণ না ব্যবহারকারী নিজে হাতে একবার অ্যাপ ওপেন করে।
     * তাই অ্যাপ ওপেন হওয়ার সময় চেক করা হয় — ব্যাকআপ "চালু" থাকার কথা থাকলেও
     * হার্টবিট অনেক পুরনো (সার্ভিস আসলে বন্ধ) হলে, এখানেই আবার চালু করে দেওয়া হয়। */
    private fun selfHealServiceIfNeeded() {
        if (!prefs.isRunning) return

        val staleThresholdMs = 5 * 60 * 1000L // ৫ মিনিট
        val elapsed = System.currentTimeMillis() - prefs.lastHeartbeat
        if (elapsed > staleThresholdMs) {
            val intent = Intent(this, BackupForegroundService::class.java)
            ContextCompat.startForegroundService(this, intent)
            ServiceWatchdogWorker.schedule(this)
            Toast.makeText(this, "备份服务已停止，现已重新启动", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateStatusText() {
        if (prefs.isRunning) {
            binding.txtStatus.text = "运行中 — 正在备份"
            binding.statusDot.setBackgroundResource(R.drawable.dot_on)
        } else {
            binding.txtStatus.text = "已停止"
            binding.statusDot.setBackgroundResource(R.drawable.dot_off)
        }
    }
}
