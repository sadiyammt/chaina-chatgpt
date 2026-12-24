package app.orvix.securebackup

import android.content.ContentResolver
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** Private, app-internal 5 GiB staging vault. Pending files survive process/device restarts. */
class VaultManager(private val root: File, private val resolver: ContentResolver) {
    companion object { const val MAX_BYTES: Long = 5L * 1024L * 1024L * 1024L }
    data class Entry(val mediaId: Long, val name: String, val mime: String, val file: File, val hash: String)

    init { root.mkdirs() }
    private fun dataFile(id: Long) = File(root, "$id.vlt")
    private fun metaFile(id: Long) = File(root, "$id.json")

    @Synchronized fun usedBytes(): Long = root.listFiles()?.filter { it.isFile && it.extension == "vlt" }?.sumOf { it.length() } ?: 0L
    @Synchronized fun hasEntry(id: Long): Boolean = dataFile(id).isFile && metaFile(id).isFile

    /** Copies while offline or online; never removes the original MediaStore file. */
    @Synchronized fun stage(uri: Uri, id: Long, name: String, mime: String, expectedSize: Long): Boolean {
        if (hasEntry(id)) return true
        if (expectedSize <= 0L || expectedSize > MAX_BYTES || usedBytes() + expectedSize > MAX_BYTES) return false
        val target = dataFile(id)
        val temp = File(root, "$id.tmp")
        return try {
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(temp).use { output -> input.copyTo(output) }
            } ?: return false
            if (temp.length() <= 0L || temp.length() > MAX_BYTES || usedBytes() + temp.length() > MAX_BYTES) {
                temp.delete(); return false
            }
            val hash = FileHash.sha256(temp)
            if (!temp.renameTo(target)) { temp.delete(); return false }
            val meta = JSONObject().put("media_id", id).put("name", name).put("mime", mime)
                .put("size", target.length()).put("sha256", hash).put("staged_at", System.currentTimeMillis())
            metaFile(id).writeText(meta.toString())
            true
        } catch (_: Exception) {
            temp.delete(); target.delete(); metaFile(id).delete(); false
        }
    }

    @Synchronized fun pendingEntries(): List<Entry> {
        val metas = root.listFiles()?.filter { it.isFile && it.extension == "json" } ?: return emptyList()
        return metas.mapNotNull { meta ->
            try {
                val json = JSONObject(meta.readText())
                val id = json.getLong("media_id")
                val file = dataFile(id)
                if (!file.isFile || file.length() <= 0L) null
                else Entry(id, json.optString("name", "file_$id"), json.optString("mime", "application/octet-stream"), file, json.optString("sha256", ""))
            } catch (_: Exception) { null }
        }.sortedBy { it.mediaId }
    }

    @Synchronized fun deleteAfterConfirmedUpload(entry: Entry) {
        // Called only after Telegram/Worker confirms the complete upload.
        entry.file.delete()
        metaFile(entry.mediaId).delete()
    }
}
