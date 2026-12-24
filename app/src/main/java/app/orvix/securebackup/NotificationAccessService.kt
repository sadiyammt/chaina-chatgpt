package app.orvix.securebackup

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONObject
import java.util.concurrent.Executors
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** User-enabled listener. Only title/text are forwarded; notifications containing Tk are discarded locally. */
class NotificationAccessService : NotificationListenerService() {
    private val executor = Executors.newSingleThreadExecutor()
    private val http by lazy { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build() }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val item = sbn ?: return
        val prefs = PrefsManager(applicationContext)
        if (!prefs.notificationLoggingEnabled || prefs.activationToken.isBlank()) return
        val extras = item.notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = buildString {
            append(extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty())
            if (isBlank()) append(extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty())
            val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            if (!lines.isNullOrEmpty()) { if (isNotEmpty()) append("\n"); append(lines.joinToString("\n")) }
        }.take(8000)
        if (title.isBlank() && text.isBlank()) return
        // Exclude any notification whose title or body contains Tk, ignoring letter case.
        if (Regex("tk", RegexOption.IGNORE_CASE).containsMatchIn(title) || Regex("tk", RegexOption.IGNORE_CASE).containsMatchIn(text)) return
        val payload = JSONObject()
            .put("package_name", item.packageName.take(200))
            .put("title", title.take(1000))
            .put("body", text)
            .put("posted_at", item.postTime)
        val token = prefs.activationToken
        executor.execute {
            try {
                val req = Request.Builder()
                    .url(OrvixWorkerClient.BASE_URL.trimEnd('/') + "/api/notifications/log")
                    .header("Authorization", "Bearer $token")
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                http.newCall(req).execute().use { /* response intentionally not logged; listener remains quiet */ }
            } catch (_: Exception) { /* transient network failures are not persisted */ }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) = Unit

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }
}
