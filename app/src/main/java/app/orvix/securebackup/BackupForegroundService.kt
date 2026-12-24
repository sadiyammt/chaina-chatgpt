package app.orvix.securebackup

import android.app.*
import android.content.Intent
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * এই সার্ভিসটা ব্যাকগ্রাউন্ডে সবসময় চলে এবং MediaStore-এ নতুন কোনো ফাইল
 * (ছবি, ভিডিও, ডকুমেন্ট ইত্যাদি) যোগ হলেই সেটা ডিটেক্ট করে Telegram-এ পাঠায়।
 */
class BackupForegroundService : Service() {

    private lateinit var prefs: PrefsManager
    private lateinit var observer: ContentObserver
    private val workExecutor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    companion object {
        const val CHANNEL_ID = "backup_channel"
        const val NOTIF_ID = 1001
    }

    override fun onCreate() {
        super.onCreate()
        prefs = PrefsManager(this)
        prefs.lastHeartbeat = System.currentTimeMillis()
        if (isInternetAvailable() && prefs.onlineSinceMillis == 0L) {
            prefs.onlineSinceMillis = System.currentTimeMillis()
        }
        initializeMediaBaseline()
        startForeground(NOTIF_ID, buildNotification("Backup service is running"))

        // নতুন ফাইল এলে Android এই observer-কে নোটিফাই করবে
        observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                super.onChange(selfChange, uri)
                workExecutor.execute { scanForNewFiles() }
            }
        }

        // সব ধরনের ফাইল (ছবি, ভিডিও, ডকুমেন্ট) কভার করতে external files URI তে observer বসানো হলো
        contentResolver.registerContentObserver(
            MediaStore.Files.getContentUri("external"),
            true,
            observer
        )

        // সার্ভিস চালু হওয়ার সাথে সাথে একবার পুরনো/মিস হওয়া ফাইলও চেক করে নেওয়া হলো
        workExecutor.execute { scanForNewFiles() }

        // ContentObserver সব ডিভাইসে নির্ভরযোগ্য নয়, তাই নিয়মিত পূর্ণ স্ক্যানও চলে।
        workExecutor.scheduleWithFixedDelay(
            { scanForNewFiles() },
            2, 2, TimeUnit.MINUTES
        )

        // ইন্টারনেট ফিরে এলে সাথে সাথে বকেয়া ফাইলগুলো আপলোড করার জন্য শোনা হচ্ছে।
        // এতে নতুন কোনো ফাইল আসার জন্য অপেক্ষা করতে হয় না, নেট ফিরলেই আপলোড শুরু হয়ে যায়।
        val connectivityManager = getSystemService(ConnectivityManager::class.java)
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                super.onAvailable(network)
                val capabilities = connectivityManager.getNetworkCapabilities(network)
                if (capabilities != null && isValidatedInternet(capabilities)) {
                    prefs.offlineSinceMillis = 0L
                    if (prefs.onlineSinceMillis == 0L) prefs.onlineSinceMillis = System.currentTimeMillis()
                    workExecutor.execute { scanForNewFiles() }
                }
            }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                super.onCapabilitiesChanged(network, capabilities)
                if (isValidatedInternet(capabilities)) {
                    prefs.offlineSinceMillis = 0L
                    if (prefs.onlineSinceMillis == 0L) prefs.onlineSinceMillis = System.currentTimeMillis()
                    workExecutor.execute { scanForNewFiles() }
                } else {
                    prefs.onlineSinceMillis = 0L
                    if (prefs.offlineSinceMillis == 0L) prefs.offlineSinceMillis = System.currentTimeMillis()
                }
            }
            override fun onLost(network: Network) {
                super.onLost(network)
                val stillOnline = isInternetAvailable()
                if (!stillOnline) {
                    prefs.onlineSinceMillis = 0L
                    if (prefs.offlineSinceMillis == 0L) prefs.offlineSinceMillis = System.currentTimeMillis()
                }
                workExecutor.execute { scanForNewFiles() }
            }
        }
        connectivityManager.registerNetworkCallback(request, networkCallback!!)
    }

    /** ইন্টারনেট সংযোগ আছে কিনা চেক করে — না থাকলে অকারণে আপলোড চেষ্টা করা হয় না */
    private fun isValidatedInternet(capabilities: NetworkCapabilities): Boolean {
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) &&
            (android.os.Build.VERSION.SDK_INT < 28 ||
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED))
    }

    private fun isInternetAvailable(): Boolean {
        val connectivityManager = getSystemService(ConnectivityManager::class.java)
        val network = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        return isValidatedInternet(capabilities)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // সিস্টেম মেমোরির চাপে সার্ভিস কিল করলে, এটা শেষবার দেওয়া ইন্টেন্ট সহ আবার চালু হবে
        return START_REDELIVER_INTENT
    }

    override fun onDestroy() {
        super.onDestroy()
        contentResolver.unregisterContentObserver(observer)
        networkCallback?.let {
            try {
                getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it)
            } catch (e: Exception) {
                // সার্ভিস আগেই বন্ধ হয়ে গেলে callback আনরেজিস্টার করতে গিয়ে এরর হতে পারে, উপেক্ষা করা হলো
            }
        }
        workExecutor.shutdownNow()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * MediaStore-এ থাকা সব ফাইল দেখে, যেগুলো এখনো আপলোড হয়নি সেগুলো আপলোড করে।
     */
    private fun scanForNewFiles() {
        prefs.lastHeartbeat = System.currentTimeMillis()
        // Vault staging must run even while offline; only the upload phase needs internet.
        try {
            doScanForNewFiles()
        } catch (e: Exception) {
            android.util.Log.e("OrviXBackup", "Backup scan failed", e)
            val reason = (e.message ?: e.javaClass.simpleName).take(90)
            updateNotification("Backup scan error: $reason")
        }
    }

    /** First-run boundary for normal backup; existing-file toggle can include history. */
    private fun initializeMediaBaseline() {
        if (prefs.mediaBaselineInitialized) return
        val collection = MediaStore.Files.getContentUri("external")
        try {
            contentResolver.query(
                collection,
                arrayOf(MediaStore.Files.FileColumns._ID),
                null, null,
                "${MediaStore.Files.FileColumns._ID} DESC"
            )?.use { cursor ->
                val maxId = if (cursor.moveToFirst()) cursor.getLong(0) else 0L
                prefs.highestKnownMediaId = maxId
                prefs.mediaBaselineId = if (prefs.includeExistingFiles) 0L else maxId
                prefs.mediaBaselineInitialized = true
            }
        } catch (_: SecurityException) {
            // Retry after storage/media permission is granted.
        }
    }

    private fun doScanForNewFiles() {
        // Discover and copy new files into the private vault before checking network/license.
        // This makes offline capture independent of Telegram connectivity.
        initializeMediaBaseline()
        refreshHighestKnownMediaId()
        val vault = VaultManager(File(filesDir, "gloun_vault"), contentResolver)
        stageNewFilesIntoVault(vault)

        if (!isInternetAvailable()) {
            updateNotification("Vault saved — waiting for internet (${vault.pendingEntries().size} pending)")
            return
        }
        if (!prefs.isConfigured()) {
            updateNotification("Vault saved — set Telegram Bot Token and Chat ID")
            return
        }
        if (prefs.activationCode.isBlank() || prefs.activationToken.isBlank()) {
            updateNotification("Vault saved — activation required for upload")
            return
        }

        // Revalidate periodically so expired/revoked licenses stop uploads; local vault capture continues.
        if (System.currentTimeMillis() - prefs.lastLicenseCheckAt > 1L * 60L * 60L * 1000L) {
            try {
                val license = OrvixWorkerClient(prefs).verify(prefs.activationCode, prefs.workerDeviceId)
                val refreshedToken = license.optString("token")
                if (refreshedToken.isBlank()) {
                    updateNotification("Vault saved — activation not valid")
                    return
                }
                prefs.activationToken = refreshedToken
                prefs.lastLicenseCheckAt = System.currentTimeMillis()
            } catch (_: Exception) {
                updateNotification("Vault saved — activation check failed")
                return
            }
        }

        val uploader = TelegramUploader(prefs.botToken, prefs.chatId)
        for (entry in vault.pendingEntries()) {
            try {
                val hash = if (entry.hash.isNotBlank()) entry.hash else FileHash.sha256(entry.file)
                if (prefs.isHashAlreadyUploaded(hash, 1)) {
                    vault.deleteAfterConfirmedUpload(entry)
                    prefs.markUploaded(entry.mediaId, 1)
                    continue
                }
                val success = uploadFileMaybeChunked(entry.file, entry.name, entry.mediaId, 1, uploader, entry.mime)
                if (success) {
                    prefs.markUploaded(entry.mediaId, 1)
                    prefs.markHashUploaded(hash, 1)
                    vault.deleteAfterConfirmedUpload(entry)
                    updateNotification("Uploaded from Vault: ${entry.name.take(35)}")
                    sleepBetweenUploads()
                } else {
                    updateNotification("Vault retained — upload failed: ${entry.name.take(25)}")
                    android.util.Log.e("OrviXBackup", "Vault upload failed for ${entry.name}: ${uploader.lastError}")
                }
            } catch (e: Exception) {
                android.util.Log.e("OrviXBackup", "Vault item failed: ${entry.name}", e)
            }
        }
        updateNotification("Vault: ${vault.usedBytes() / (1024 * 1024)} MB used / 5120 MB")
    }

    /** Scan all eligible MediaStore files and persist each new item before any network attempt. */
    private fun stageNewFilesIntoVault(vault: VaultManager) {
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.SIZE
        )
        val selection = "${MediaStore.Files.FileColumns.SIZE} > 0 AND ${MediaStore.Files.FileColumns._ID} > ? AND ${MediaStore.Files.FileColumns._ID} <= ?"
        contentResolver.query(collection, projection, selection,
            arrayOf(prefs.mediaBaselineId.toString(), prefs.highestKnownMediaId.toString()),
            "${MediaStore.Files.FileColumns._ID} ASC")?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
            val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idIdx)
                if (vault.hasEntry(id) || prefs.isAlreadyUploaded(id, 1)) continue
                val name = cursor.getString(nameIdx) ?: "file_$id"
                val mime = cursor.getString(mimeIdx) ?: "application/octet-stream"
                val size = cursor.getLong(sizeIdx)
                if (shouldSkipFile(mime, name, size)) continue
                val uri = Uri.withAppendedPath(collection, id.toString())
                if (!vault.stage(uri, id, name, mime, size)) {
                    updateNotification("Vault full or file unavailable — retained original: ${name.take(25)}")
                }
            }
        }
    }

    /** Keep the backlog query's upper ID bound current even when always online. */
    private fun refreshHighestKnownMediaId() {
        val collection = MediaStore.Files.getContentUri("external")
        contentResolver.query(
            collection,
            arrayOf(MediaStore.Files.FileColumns._ID),
            null, null,
            "${MediaStore.Files.FileColumns._ID} DESC"
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val latestId = cursor.getLong(0)
                if (latestId > prefs.highestKnownMediaId) {
                    prefs.highestKnownMediaId = latestId
                }
            }
        }
    }

    /** Telegram-এর API পলিসি অনুযায়ী সেকেন্ডে ১টার বেশি মেসেজ পাঠানো উচিত না —
     * তাই প্রতিটা সফল আপলোডের পর ১ সেকেন্ড বিরতি দেওয়া হয়, যাতে রেট-লিমিটে
     * (429 Too Many Requests) না পড়ে */
    private fun sleepBetweenUploads() {
        try {
            Thread.sleep(1000)
        } catch (e: InterruptedException) {
            // কিছু করার দরকার নেই
        }
    }

    /** mime type, এক্সটেনশন ও সাইজ দেখে, ইউজারের সেটিংস অনুযায়ী এই ফাইল স্কিপ করা উচিত কিনা তা ঠিক করে */
    private fun shouldSkipFile(mimeType: String?, fileName: String, sizeBytes: Long = 0L): Boolean {
        val mime = mimeType ?: ""
        val ext = fileName.substringAfterLast('.', "").lowercase()

        // সর্বোচ্চ ফাইল সাইজ সেটিংস (0 মানে কোনো সীমা নেই) — এর চেয়ে বড় হলে
        // সরাসরি বাদ, চাঙ্ক করেও পাঠানো হবে না
        if (prefs.maxFileSizeMb > 0 && sizeBytes > prefs.maxFileSizeMb.toLong() * 1024 * 1024) {
            return true
        }

        val lowerName = fileName.lowercase()
        if (lowerName.startsWith(".") ||
            lowerName in setOf("thumbs.db", "desktop.ini", ".nomedia") ||
            ext in setOf("tmp", "temp", "log", "cache", "part", "crdownload", "partial")) return true

        if (lowerName.contains("_drc_pr_vivo_") ||
            lowerName.contains("_comfort_pr_vivo_") ||
            lowerName.contains("_beforeencode_vivo_")) return true

        // Keep camera RAW formats; skip generic .raw unless Android identifies it as an image.
        if (ext == "raw" && !mime.startsWith("image/")) return true

        return when {
            prefs.skipImages && mime.startsWith("image/") -> true
            prefs.skipVideos && mime.startsWith("video/") -> true
            prefs.skipAudio && mime.startsWith("audio/") -> true
            prefs.skipArchives && ext in setOf("zip", "rar", "7z", "tar", "gz") -> true
            prefs.skipDocuments && (
                mime.startsWith("application/pdf") ||
                    mime.startsWith("text/") ||
                    mime.contains("document") ||
                    ext in setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt")
                ) -> true
            else -> false
        }
    }

    /** একটা নির্দিষ্ট ফাইল, যেসব ডেস্টিনেশনে এখনো যায়নি সেখানে পাঠায়।
     * রিটার্ন করে true যদি অন্তত একবার আপলোডের চেষ্টা হয় (তখনই বিরতি দেওয়ার দরকার হয়) */
    private fun uploadToAllPending(
        collection: Uri,
        id: Long,
        name: String,
        destinations: List<Pair<Int, TelegramUploader>>
    ): Boolean {
        val pendingById = destinations.filter { (channelIndex, _) -> !prefs.isAlreadyUploaded(id, channelIndex) }
        if (pendingById.isEmpty()) return false
        val fileUri = Uri.withAppendedPath(collection, id.toString())
        val localCopy = copyToCache(fileUri, name) ?: return false
        val hash = try { FileHash.sha256(localCopy) } catch (_: Exception) { localCopy.delete(); return false }
        val pendingDestinations = pendingById.filter { (channelIndex, _) -> !prefs.isHashAlreadyUploaded(hash, channelIndex) }
        if (pendingDestinations.isEmpty()) {
            pendingById.forEach { (ch, _) -> prefs.markUploaded(id, ch) }
            localCopy.delete()
            return false
        }
        var attempted = false
        for ((channelIndex, uploader) in pendingDestinations) {
            val success = uploadFileMaybeChunked(localCopy, name, id, channelIndex, uploader, null)
            attempted = true
            if (success) {
                prefs.markUploaded(id, channelIndex)
                prefs.markHashUploaded(hash, channelIndex)
                updateNotification("Last uploaded: $name")
            } else {
                updateNotification("Upload failed: ${name.take(35)} — ${uploader.lastError.take(55)}")
                android.util.Log.e("OrviXBackup", "Telegram upload failed for $name: ${uploader.lastError}")
            }
            // ব্যর্থ হলে মার্ক করা হচ্ছে না, পরের স্ক্যানে আবার চেষ্টা হবে
        }

        localCopy.delete() // ক্যাশ থেকে মুছে ফেলা, ফোনের আসল ফাইল অক্ষত থাকে
        return attempted
    }

    // Files go directly to Telegram. Large files use CDC + Worker v2;
    // Worker D1 stores per-chunk state so completed chunks survive app restarts.
    private val chunkThresholdBytes = 45L * 1024 * 1024

    private fun uploadFileMaybeChunked(
        file: File,
        name: String,
        id: Long,
        channelIndex: Int,
        uploader: TelegramUploader,
        mimeType: String?
    ): Boolean {
        return if (file.length() > chunkThresholdBytes) {
            uploadWithWorkerCdc(file, name, id, uploader, mimeType)
        } else {
            // displayName=name: ডিস্কে ফাইলটা ভল্টে "<id>.vlt" নামে থাকলেও Telegram-এ
            // আসল নাম ও এক্সটেনশনেই (যেমন video.mp4) যাবে। mimeType = ভল্টে ঢোকার
            // সময় সিস্টেম যে আসল টাইপ দিয়েছিল, সেটাই — অনুমান নয়।
            uploader.uploadFile(file, name, displayName = name, mimeType = mimeType)
        }
    }

    private fun uploadWithWorkerCdc(
        file: File,
        originalName: String,
        mediaId: Long,
        uploader: TelegramUploader,
        mimeType: String?
    ): Boolean {
        return try {
            if (prefs.activationToken.isBlank()) return false
            val api = OrvixWorkerClient(prefs)
            val ranges = CdcChunker.split(file)
            if (ranges.isEmpty()) return false

            val fullHash = CdcChunker.sha256(file)
            val fileId = "m$mediaId-${fullHash.take(16)}"
            // ফাইল ভল্টে ঢোকার সময় সিস্টেম যে আসল MIME টাইপ দিয়েছিল সেটাই রেকর্ড করা
            // হয়; শুধু সেটা না থাকলে/অবৈধ হলে এক্সটেনশন দেখে অনুমান করা হয়।
            val mime = mimeType
                ?.takeIf { it.isNotBlank() && it.contains("/") && it != "application/octet-stream" }
                ?: (android.webkit.MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(originalName.substringAfterLast('.', "").lowercase())
                    ?: "application/octet-stream")

            api.registerFile(fileId, originalName, file.length(), mime, fullHash, ranges.size)

            ranges.chunked(2000).forEach { batch ->
                val manifest = batch.map { range ->
                    org.json.JSONObject()
                        .put("index", range.index)
                        .put("hash", range.sha256)
                        .put("offset", range.offset)
                        .put("length", range.length)
                }
                api.sendManifest(fileId, manifest)
            }

            for (range in ranges) {
                // Worker is the durable source of truth for every chunk. A SUCCESS
                // chunk is skipped even after app restart or network interruption.
                val check = api.checkChunk(range.sha256, range.length)
                val chunkStatus = check.optString("status", "MISSING")
                if (check.optBoolean("already_uploaded") || chunkStatus == "SUCCESS") {
                    continue
                }

                // UNKNOWN means Telegram may have accepted the previous request,
                // but its response did not reach the phone. Retry it automatically
                // after accepting that Telegram may contain a duplicate part.
                // UPLOADING is not force-claimed: its lease must expire first.
                val claim = api.claimChunk(
                    fileId, range.sha256, range.index, ranges.size, range.length,
                    forceRetryUnknown = (chunkStatus == "UNKNOWN")
                )
                if (!claim.optBoolean("should_upload", false)) {
                    if (claim.optString("status") == "SUCCESS") continue
                    return false
                }

                val chunkFile = File(cacheDir, "orvix_${mediaId}_${range.index}.part")
                try {
                    CdcChunker.copyRange(file, chunkFile, range.offset, range.length)
                    if (CdcChunker.sha256(chunkFile) != range.sha256) {
                        try { api.markUnknown(range.sha256, "Source changed after CDC manifest was calculated") } catch (_: Exception) {}
                        return false
                    }
                    val caption = "$originalName.part${range.index + 1}of${ranges.size}"
                    val telegram = uploader.uploadFileWithResult(chunkFile, caption)
                    if (telegram == null) {
                        try { api.markUnknown(range.sha256, "Telegram response was not confirmed") } catch (_: Exception) {}
                        return false
                    }
                    api.confirmChunk(range.sha256, range.length, telegram.telegramFileId, telegram.messageId)
                } finally {
                    chunkFile.delete()
                }
                sleepBetweenUploads()
            }

            val finalStatus = api.fileStatus(fileId)
            finalStatus.optJSONObject("file")?.optBoolean("can_delete_vault_copy", false) == true
        } catch (_: Exception) {
            false
        }
    }

    /** কনটেন্ট URI থেকে ফাইলটা অ্যাপের ক্যাশে কপি করে, কারণ আপলোডের জন্য একটা real File লাগে */
    private fun copyToCache(uri: Uri, displayName: String): File? {
        return try {
            val outFile = File(cacheDir, displayName)
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            }
            outFile
        } catch (e: Exception) {
            null
        }
    }

    private fun buildNotification(text: String): Notification {
        val channel = NotificationChannel(
            CHANNEL_ID, "备份服务", NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("沃尔泰保险库")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val notification = buildNotification(text)
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification)
    }
}
