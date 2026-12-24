package app.orvix.securebackup

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/** Streaming SHA-256: large files are processed without loading them wholly into memory. */
object FileHash {
    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count > 0) digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
