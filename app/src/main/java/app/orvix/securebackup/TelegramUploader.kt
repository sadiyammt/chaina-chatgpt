package app.orvix.securebackup

import android.content.ContentResolver
import android.net.Uri
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Telegram Bot API-র sendDocument এন্ডপয়েন্ট ব্যবহার করে ফাইল পাঠায়।
 * sendDocument ব্যবহার করা হয়েছে (sendPhoto নয়) কারণ এতে ছবি/ভিডিও/যেকোনো
 * ফাইল অরিজিনাল কোয়ালিটিতে যায়, Telegram কম্প্রেস করে না।
 */
class TelegramUploader(private val botToken: String, private val chatId: String) {

    @Volatile var lastError: String = "No response"
        private set

    // বড় ফাইলে আপলোড সময় বেশি লাগে — আগে টাইমআউট কম থাকায় সার্ভারে ফাইল
    // পৌঁছানোর পরও ক্লায়েন্ট-সাইডে "ব্যর্থ" ধরে নিয়ে আবার পাঠানোর (ডুপ্লিকেট) সম্ভাবনা ছিল
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(300, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    /**
     * localFile: আপলোড করার জন্য ক্যাশে কপি করা আসল ফাইল
     * caption: ফাইলের নাম/পাথ ক্যাপশন হিসেবে দেখানো হবে, যাতে কোনটা কী বোঝা যায়
     *
     * রিটার্ন করে true যদি সফল হয়, false হলে কলিং কোড পরে আবার চেষ্টা করবে।
     */
    data class UploadResult(val telegramFileId: String, val messageId: Long)

    /**
     * displayName: আসল ফাইলের নাম (যেমন "video.mp4"), যেটা Telegram-এ document-এর
     * নাম ঠিক করতে ব্যবহার হয়। ডিফল্টে localFile.name ব্যবহার হতো, কিন্তু ভল্টে
     * স্টেজ করা ফাইলগুলোর ডিস্কে নাম থাকে "<id>.vlt" — সেটা সরাসরি পাঠালে Telegram-এ
     * ফাইলটা .vlt এক্সটেনশনে চলে যেত। তাই caller সবসময় আসল নামটা দেবে।
     *
     * mimeType: ফাইলটা যখন MediaStore থেকে ভল্টে কপি হয়, তখন Android নিজেই আসল
     * MIME টাইপ জানিয়ে দেয় (যেমন "video/mp4", "image/png")। সেই আসল টাইপটাই এখানে
     * সরাসরি ব্যবহার হয় — এক্সটেনশন দেখে অনুমান করা হয় না, তাই ফাইল ভল্টে যেভাবে
     * ঢুকেছিল, Telegram-এ ঠিক সেভাবেই (একই টাইপে) যায়, কোনো তালিকার উপর নির্ভর না করে।
     * mimeType ফাঁকা বা অবৈধ হলে তখনই শুধু displayName-এর এক্সটেনশন দেখে অনুমান করা হয়।
     */
    fun uploadFile(localFile: File, caption: String, displayName: String = localFile.name, mimeType: String? = null): Boolean =
        uploadFileWithResult(localFile, caption, displayName, mimeType) != null

    /** Return Telegram file_id/message_id only after Telegram confirms success. */
    fun uploadFileWithResult(localFile: File, caption: String, displayName: String = localFile.name, mimeType: String? = null): UploadResult? {
        if (!localFile.exists() || localFile.length() == 0L) {
            lastError = "File missing or empty"
            return null
        }
        if (localFile.length() > 50L * 1024 * 1024) {
            lastError = "File exceeds Telegram 50 MB limit; Worker chunk upload is required"
            return null
        }

        // আসল MIME টাইপ (ভল্টে ঢোকার সময় সিস্টেম যেটা দিয়েছিল) থাকলে সেটাই ব্যবহার হবে।
        // "application/octet-stream" বা ফাঁকা/অবৈধ হলে ধরে নেওয়া হয় টাইপ জানা নেই,
        // তখনই শুধু নাম দেখে অনুমান করা হয়।
        val resolvedType = mimeType
            ?.takeIf { it.isNotBlank() && it.contains("/") && it != "application/octet-stream" }
            ?.toMediaTypeOrNull()
            ?: guessMediaType(displayName)

        val requestBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId)
            .addFormDataPart("caption", caption.take(1024))
            .addFormDataPart("document", displayName, localFile.asRequestBody(resolvedType))
            .build()

        val request = Request.Builder()
            .url("https://api.telegram.org/bot$botToken/sendDocument")
            .post(requestBody)
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                val raw = response.body?.string() ?: ""
                if (!response.isSuccessful) {
                    lastError = "HTTP ${response.code}: ${raw.take(160)}"
                    return null
                }
                val json = JSONObject(raw)
                if (!json.optBoolean("ok", false)) {
                    lastError = json.optString("description", "Telegram API rejected upload").take(160)
                    return null
                }
                val message = json.optJSONObject("result")
                // Telegram returns the media object matching the method/content type.
                // Do not assume every successful media response is under "document".
                val fileId = extractTelegramFileId(message)
                if (fileId.isBlank()) {
                    lastError = "Telegram ok=true but result has no supported file_id: ${raw.take(240)}"
                    return null
                }
                lastError = "OK"
                UploadResult(fileId, message?.optLong("message_id", 0L) ?: 0L)
            }
        } catch (e: Exception) {
            lastError = (e.message ?: e.javaClass.simpleName).take(160)
            null
        }
    }


    /** Extract file_id from any Telegram message media object. */
    private fun extractTelegramFileId(message: JSONObject?): String {
        if (message == null) return ""
        val mediaKeys = listOf(
            "document", "video", "audio", "animation", "voice", "video_note", "sticker"
        )
        for (key in mediaKeys) {
            val id = message.optJSONObject(key)?.optString("file_id").orEmpty()
            if (id.isNotBlank() && id != "null") return id
        }
        // sendPhoto returns an array of PhotoSize objects; use the largest variant.
        val photos = message.optJSONArray("photo")
        if (photos != null && photos.length() > 0) {
            for (i in photos.length() - 1 downTo 0) {
                val id = photos.optJSONObject(i)?.optString("file_id").orEmpty()
                if (id.isNotBlank() && id != "null") return id
            }
        }
        return ""
    }

    private fun guessMediaType(fileName: String) = when {
        // ছবি
        fileName.endsWith(".jpg", true) || fileName.endsWith(".jpeg", true) -> "image/jpeg".toMediaTypeOrNull()
        fileName.endsWith(".png", true) -> "image/png".toMediaTypeOrNull()
        fileName.endsWith(".gif", true) -> "image/gif".toMediaTypeOrNull()
        fileName.endsWith(".webp", true) -> "image/webp".toMediaTypeOrNull()
        fileName.endsWith(".heic", true) -> "image/heic".toMediaTypeOrNull()
        fileName.endsWith(".heif", true) -> "image/heif".toMediaTypeOrNull()
        fileName.endsWith(".bmp", true) -> "image/bmp".toMediaTypeOrNull()
        // ভিডিও
        fileName.endsWith(".mp4", true) -> "video/mp4".toMediaTypeOrNull()
        fileName.endsWith(".mkv", true) -> "video/x-matroska".toMediaTypeOrNull()
        fileName.endsWith(".mov", true) -> "video/quicktime".toMediaTypeOrNull()
        fileName.endsWith(".avi", true) -> "video/x-msvideo".toMediaTypeOrNull()
        fileName.endsWith(".3gp", true) -> "video/3gpp".toMediaTypeOrNull()
        fileName.endsWith(".webm", true) -> "video/webm".toMediaTypeOrNull()
        // অডিও
        fileName.endsWith(".mp3", true) -> "audio/mpeg".toMediaTypeOrNull()
        fileName.endsWith(".m4a", true) -> "audio/mp4".toMediaTypeOrNull()
        fileName.endsWith(".wav", true) -> "audio/wav".toMediaTypeOrNull()
        fileName.endsWith(".ogg", true) -> "audio/ogg".toMediaTypeOrNull()
        fileName.endsWith(".flac", true) -> "audio/flac".toMediaTypeOrNull()
        fileName.endsWith(".aac", true) -> "audio/aac".toMediaTypeOrNull()
        // ডকুমেন্ট
        fileName.endsWith(".pdf", true) -> "application/pdf".toMediaTypeOrNull()
        fileName.endsWith(".txt", true) -> "text/plain".toMediaTypeOrNull()
        fileName.endsWith(".doc", true) -> "application/msword".toMediaTypeOrNull()
        fileName.endsWith(".docx", true) -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document".toMediaTypeOrNull()
        fileName.endsWith(".xls", true) -> "application/vnd.ms-excel".toMediaTypeOrNull()
        fileName.endsWith(".xlsx", true) -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet".toMediaTypeOrNull()
        fileName.endsWith(".ppt", true) -> "application/vnd.ms-powerpoint".toMediaTypeOrNull()
        fileName.endsWith(".pptx", true) -> "application/vnd.openxmlformats-officedocument.presentationml.presentation".toMediaTypeOrNull()
        fileName.endsWith(".csv", true) -> "text/csv".toMediaTypeOrNull()
        // আর্কাইভ
        fileName.endsWith(".zip", true) -> "application/zip".toMediaTypeOrNull()
        fileName.endsWith(".rar", true) -> "application/vnd.rar".toMediaTypeOrNull()
        fileName.endsWith(".7z", true) -> "application/x-7z-compressed".toMediaTypeOrNull()
        else -> "application/octet-stream".toMediaTypeOrNull()
    }
}
