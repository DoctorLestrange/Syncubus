package ca.pkay.rcloneexplorer.util

import android.content.Context
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets

object SyncLog {
    @JvmField
    val TIMESTAMP = "timestamp"

    @JvmStatic
    fun wipeLogsSync(c: Context) = synchronized(fileLock) {
        ca.pkay.rcloneexplorer.security.VaultCrypto.secureDelete(File(c.filesDir, "sync.log"))
        ca.pkay.rcloneexplorer.security.VaultCrypto.secureDelete(File(c.filesDir, "sync.log.tmp"))
    }
    @JvmField
    val TITLE = "title"
    @JvmField
    val CONTENT = "content"
    @JvmField
    val TYPE = "type"

    const val TYPE_ERROR = 0
    const val TYPE_INFO = 1

    private const val MAX_LOG_BYTES = 1024L * 1024L // 1 MiB cap
    private const val MAX_ENTRY_CHARS = 16 * 1024
    private const val RETAIN_TARGET_BYTES = 512L * 1024L
    private val fileLock = Any()

    @JvmStatic
    fun getLog(c: Context): ArrayList<JSONObject> = synchronized(fileLock) {
        val log = File(c.filesDir.path, "sync.log")
        if (!log.exists()) return@synchronized ArrayList()
        val jsons = ArrayList<JSONObject>()
        try {
            BufferedReader(InputStreamReader(FileInputStream(log), StandardCharsets.UTF_8)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val text = line ?: continue
                    if (text.isBlank()) continue
                    try {
                        jsons.add(JSONObject(text))
                    } catch (_: JSONException) {
                    }
                }
            }
        } catch (_: IOException) {
        }
        jsons.reverse()
        jsons
    }

    private fun appendLog(c: Context, entry: String) = synchronized(fileLock) {
        if (ca.pkay.rcloneexplorer.security.VaultManager.isLocked(c)) return@synchronized
        val log = File(c.filesDir.path, "sync.log")
        try {
            if (log.exists() && log.length() > MAX_LOG_BYTES) {
                val tailBytes = RandomAccessFile(log, "r").use { raf ->
                    val len = raf.length()
                    val start = (len - RETAIN_TARGET_BYTES).coerceAtLeast(0L)
                    raf.seek(start)
                    val buf = ByteArray((len - start).toInt())
                    raf.readFully(buf)
                    // Drop partial first line if we started mid-file.
                    if (start > 0L) {
                        val firstNl = buf.indexOf('\n'.code.toByte())
                        if (firstNl >= 0 && firstNl + 1 < buf.size) {
                            buf.copyOfRange(firstNl + 1, buf.size)
                        } else {
                            ByteArray(0)
                        }
                    } else {
                        buf
                    }
                }
                val tmp = File(log.parentFile, "${log.name}.tmp")
                FileOutputStream(tmp, false).use { fos ->
                    fos.write(tailBytes)
                    val lineBytes = (entry + "\n").toByteArray(StandardCharsets.UTF_8)
                    fos.write(lineBytes)
                    fos.flush()
                    fos.fd.sync()
                }
                if (!tmp.renameTo(log)) {
                    FileOutputStream(log, false).use { fos ->
                        tmp.inputStream().use { it.copyTo(fos) }
                        fos.flush()
                        fos.fd.sync()
                    }
                    tmp.delete()
                }
                return@synchronized
            }
            BufferedWriter(OutputStreamWriter(FileOutputStream(log, true), StandardCharsets.UTF_8)).use { writer ->
                writer.write(entry)
                writer.newLine()
                writer.flush()
            }
        } catch (_: Exception) {
        }
    }

    @JvmStatic
    fun log(c: Context, title: String, content: String, type: Int): Long {
        val safeTitle = ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(
            if (title.length > 512) title.substring(0, 512) else title
        )
        val safeContent = ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(
            if (content.length > MAX_ENTRY_CHARS) content.substring(0, MAX_ENTRY_CHARS) else content
        )
        val json = JSONObject()
        val now = System.currentTimeMillis()
        try {
            json.put(TIMESTAMP, now)
            json.put(CONTENT, safeContent)
            json.put(TITLE, safeTitle)
            json.put(TYPE, type)
        } catch (_: JSONException) {
        }
        appendLog(c, json.toString())
        return now
    }

    @JvmStatic
    fun error(c: Context, title: String, content: String): Long =
        log(c, title, content, TYPE_ERROR)

    @JvmStatic
    fun info(c: Context, title: String, content: String): Long =
        log(c, title, content, TYPE_INFO)

    @JvmStatic
    fun delete(c: Context) = synchronized(fileLock) {
        val log = File(c.filesDir.path, "sync.log")
        if (log.exists()) {
            log.delete()
        }
    }
}
