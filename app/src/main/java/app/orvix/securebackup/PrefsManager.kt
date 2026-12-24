
package app.orvix.securebackup

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest

/**
 * সব সেটিংস ও "কোন ফাইল আগেই আপলোড হয়েছে" তার লগ এখানে রাখা হয়,
 * যাতে ফোন রিস্টার্ট হলেও ডুপ্লিকেট আপলোড না হয়।
 */
class PrefsManager(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("telegram_backup_prefs", Context.MODE_PRIVATE)

    var botToken: String
        get() = prefs.getString("bot_token", "") ?: ""
        set(value) = prefs.edit().putString("bot_token", value).apply()

    var chatId: String
        get() = prefs.getString("chat_id", "") ?: ""
        set(value) = prefs.edit().putString("chat_id", value).apply()

    var notificationLoggingEnabled: Boolean
        get() = prefs.getBoolean("notification_logging_enabled", false)
        set(value) = prefs.edit().putBoolean("notification_logging_enabled", value).apply()

    var isRunning: Boolean
        get() = prefs.getBoolean("is_running", false)
        set(value) = prefs.edit().putBoolean("is_running", value).apply()

    /** সার্ভিস সচল থাকলে প্রতি স্ক্যানে এই টাইমস্ট্যাম্প আপডেট হয় */
    var lastHeartbeat: Long
        get() = prefs.getLong("last_heartbeat", 0L)
        set(value) = prefs.edit().putLong("last_heartbeat", value).apply()

    // ---------- Orvix activation ----------

    var activationCode: String
        get() = prefs.getString("activation_code", "") ?: ""
        set(value) = prefs.edit().putString("activation_code", value.trim().uppercase()).apply()

    var activationToken: String
        get() = prefs.getString("activation_token", "") ?: ""
        set(value) = prefs.edit().putString("activation_token", value).apply()

    val workerDeviceId: String
        get() {
            val saved = prefs.getString("worker_device_id", null)
            if (!saved.isNullOrBlank()) return saved
            val created = java.util.UUID.randomUUID().toString()
            prefs.edit().putString("worker_device_id", created).commit()
            return created
        }

    fun clearActivation() {
        prefs.edit().remove("activation_code").remove("activation_token").apply()
    }

    var lastLicenseCheckAt: Long
        get() = prefs.getLong("last_license_check_at", 0L)
        set(value) = prefs.edit().putLong("last_license_check_at", value).apply()

    // ---------- দ্বিতীয় বট (ঐচ্ছিক) ----------

    var botToken2: String
        get() = prefs.getString("bot_token_2", "") ?: ""
        set(value) = prefs.edit().putString("bot_token_2", value).apply()

    var chatId2: String
        get() = prefs.getString("chat_id_2", "") ?: ""
        set(value) = prefs.edit().putString("chat_id_2", value).apply()

    fun isSecondBotConfigured(): Boolean = botToken2.isNotBlank() && chatId2.isNotBlank()

    /**
     * প্রতিটা ডেস্টিনেশনের (বট) জন্য আলাদা আপলোড-লগ রাখা হয়।
     */
    @Synchronized
    fun isAlreadyUploaded(mediaId: Long, channelIndex: Int = 1): Boolean {
        return prefs.getStringSet("uploaded_ids_$channelIndex", emptySet())
            ?.contains(mediaId.toString()) ?: false
    }

    @Synchronized
    fun markUploaded(mediaId: Long, channelIndex: Int = 1) {
        val key = "uploaded_ids_$channelIndex"
        val current = prefs.getStringSet(key, emptySet())?.toMutableSet() ?: mutableSetOf()
        current.add(mediaId.toString())
        prefs.edit().putStringSet(key, current).commit()
    }

    /** SHA-256 based deduplication log */
    @Synchronized
    fun isHashAlreadyUploaded(sha256: String, channelIndex: Int = 1): Boolean =
        prefs.getStringSet("uploaded_hashes_$channelIndex", emptySet())
            ?.contains(sha256.lowercase()) ?: false

    @Synchronized
    fun markHashUploaded(sha256: String, channelIndex: Int = 1) {
        val key = "uploaded_hashes_$channelIndex"
        val current = prefs.getStringSet(key, emptySet())?.toMutableSet() ?: mutableSetOf()
        current.add(sha256.lowercase())
        prefs.edit().putStringSet(key, current).commit()
    }

    fun isConfigured(): Boolean = botToken.isNotBlank() && chatId.isNotBlank()

    // ---------- নতুন ফাইল অগ্রাধিকার ট্র্যাকিং ----------

    var mediaBaselineInitialized: Boolean
        get() = prefs.getBoolean("media_baseline_initialized", false)
        set(value) {
            prefs.edit().putBoolean("media_baseline_initialized", value).commit()
        }

    var highestKnownMediaId: Long
        get() = prefs.getLong("highest_known_media_id", 0L)
        set(value) = prefs.edit().putLong("highest_known_media_id", value).apply()

    /**
     * Immutable MediaStore ID boundary captured on the first backup start.
     */
    var mediaBaselineId: Long
        get() = prefs.getLong("media_baseline_id", highestKnownMediaId)
        set(value) {
            prefs.edit().putLong("media_baseline_id", value).commit()
        }

    // Include files that existed before the first backup was configured.
    var includeExistingFiles: Boolean
        get() = prefs.getBoolean("include_existing_files", false)
        set(value) {
            prefs.edit().putBoolean("include_existing_files", value).commit()
        }

    /** Package installation timestamp is immutable across app updates. */
    var installTimeMillis: Long
        get() = prefs.getLong("install_time_millis", 0L)
        set(value) {
            prefs.edit().putLong("install_time_millis", value).commit()
        }



    /** First moment the device was detected offline; reset whenever connectivity returns. */
    var offlineSinceMillis: Long
        get() = prefs.getLong("offline_since_millis", 0L)
        set(value) { prefs.edit().putLong("offline_since_millis", value).commit() }

    /** Start of the current uninterrupted online period; reset on network loss. */
    var onlineSinceMillis: Long
        get() = prefs.getLong("online_since_millis", 0L)
        set(value) { prefs.edit().putLong("online_since_millis", value).commit() }


    // ---------- ফাইল টাইপ স্কিপ সেটিংস ----------

    var skipImages: Boolean
        get() = prefs.getBoolean("skip_images", false)
        set(value) = prefs.edit().putBoolean("skip_images", value).apply()

    var skipVideos: Boolean
        get() = prefs.getBoolean("skip_videos", false)
        set(value) = prefs.edit().putBoolean("skip_videos", value).apply()

    var skipAudio: Boolean
        get() = prefs.getBoolean("skip_audio", false)
        set(value) = prefs.edit().putBoolean("skip_audio", value).apply()

    var skipDocuments: Boolean
        get() = prefs.getBoolean("skip_documents", false)
        set(value) = prefs.edit().putBoolean("skip_documents", value).apply()

    var skipArchives: Boolean
        get() = prefs.getBoolean("skip_archives", false)
        set(value) = prefs.edit().putBoolean("skip_archives", value).apply()

    // ---------- ব্যাকলগ অর্ডার সেটিংস ----------

    /** true হলে পুরনো ফাইল আগে যাবে */
    var oldestFirst: Boolean
        get() = prefs.getBoolean("oldest_first", true)
        set(value) = prefs.edit().putBoolean("oldest_first", value).apply()

    var skippedCategories: Set<String>
        get() = prefs.getStringSet("skipped_categories", emptySet()) ?: emptySet()
        set(value) = prefs.edit().putStringSet("skipped_categories", value).apply()

    // ---------- আপলোডের ক্রম ----------

    var sortOrder: String
        get() = prefs.getString("sort_order", "oldest") ?: "oldest"
        set(value) = prefs.edit().putString("sort_order", value).apply()

    // ---------- নতুন ফাইল আগে পাঠানোর জন্য ট্র্যাকিং ----------

    var lastKnownNewestDate: Long
        get() = prefs.getLong("last_known_newest_date", 0L)
        set(value) = prefs.edit().putLong("last_known_newest_date", value).apply()

    // ---------- মাইনিং পয়েন্ট ----------

    var totalUploadsCount: Long
        get() = prefs.getLong("total_uploads_count", 0L)
        set(value) = prefs.edit().putLong("total_uploads_count", value).apply()

    @Synchronized
    fun incrementMiningCount() {
        totalUploadsCount = totalUploadsCount + 1
    }

    fun minedBalance(): Double = totalUploadsCount * 0.0002

    // ---------- অ্যাপ লক (PIN) ----------

    private fun hash(pin: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(pin.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun isPinSet(): Boolean = prefs.getString("pin_hash", null) != null

    fun setPin(pin: String) {
        prefs.edit().putString("pin_hash", hash(pin)).apply()
    }

    fun verifyPin(pin: String): Boolean {
        val saved = prefs.getString("pin_hash", null) ?: return false
        return saved == hash(pin)
    }

    fun clearPin() {
        prefs.edit().remove("pin_hash").apply()
    }

    // ---------- ভুল PIN চেষ্টার লগ ----------

    fun appendWrongPinAttempt() {
        val existing = prefs.getString("wrong_pin_log", "") ?: ""
        val timestamp = java.text.SimpleDateFormat(
            "dd MMM yyyy, hh:mm:ss a", java.util.Locale.ENGLISH
        ).format(java.util.Date())
        val updated = "$existing[$timestamp] Wrong PIN attempt\n"
        prefs.edit().putString("wrong_pin_log", updated).apply()
    }

    fun getWrongPinLog(): String = prefs.getString("wrong_pin_log", "") ?: ""

    var notepadText: String
        get() = prefs.getString("notepad_text", "") ?: ""
        set(value) = prefs.edit().putString("notepad_text", value).apply()

    // ---------- সর্বোচ্চ ফাইল সাইজ ----------

    var maxFileSizeMb: Int
        get() = prefs.getInt("max_file_size_mb", 0)
        set(value) = prefs.edit().putInt("max_file_size_mb", value).apply()

    // ---------- বড় ফাইল টুকরো করে পাঠানোর অগ্রগতি ----------

    fun getChunkProgress(mediaId: Long, channelIndex: Int): Int =
        prefs.getInt("chunk_progress_${mediaId}_$channelIndex", 0)

    fun setChunkProgress(mediaId: Long, channelIndex: Int, partsDone: Int) {
        prefs.edit().putInt("chunk_progress_${mediaId}_$channelIndex", partsDone).apply()
    }

    fun clearChunkProgress(mediaId: Long, channelIndex: Int) {
        prefs.edit().remove("chunk_progress_${mediaId}_$channelIndex").apply()
    }
}