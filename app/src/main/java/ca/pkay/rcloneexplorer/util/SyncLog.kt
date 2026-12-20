package ca.pkay.rcloneexplorer.util

import android.content.Context
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileWriter
import java.io.IOException
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

object SyncLog {
    @JvmField
    val TIMESTAMP = "timestamp"
    @JvmField
    val TITLE = "title"
    @JvmField
    val CONTENT = "content"
    @JvmField
    val TYPE = "type"

    const val TYPE_ERROR = 0
    const val TYPE_INFO = 1

    @JvmStatic
    fun getLog(c: Context): ArrayList<JSONObject> {
        val log = File(c.filesDir.path, "sync.log")
        val content = StringBuilder()
        try {
            InputStreamReader(FileInputStream(log), StandardCharsets.UTF_8).use { reader ->
                val buffer = CharArray(4096)
                var numRead: Int
                while (reader.read(buffer, 0, buffer.size).also { numRead = it } > 0) {
                    content.append(buffer, 0, numRead)
                }
            }
        } catch (e: IOException) {
            e.printStackTrace()
        }

        val lines = content.toString().split(Regex("\\r?\\n"))
        val jsons = ArrayList<JSONObject>()
        for (line in lines) {
            try {
                jsons.add(JSONObject(line))
            } catch (ignored: JSONException) {
            }
        }
        jsons.reverse()
        return jsons
    }

    private fun appendLog(c: Context, entry: String) {
        val log = File(c.filesDir.path, "sync.log")
        try {
            FileWriter(log, true).use { writer ->
                writer.append(System.lineSeparator())
                writer.append(entry)
                writer.flush()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    @JvmStatic
    fun log(c: Context, title: String, content: String, type: Int): Long {
        val json = JSONObject()
        val now = System.currentTimeMillis()
        try {
            json.put(TIMESTAMP, now)
            json.put(CONTENT, content)
            json.put(TITLE, title)
            json.put(TYPE, type)
        } catch (e: JSONException) {
            e.printStackTrace()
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
    fun delete(c: Context) {
        val log = File(c.filesDir.path, "sync.log")
        if (log.exists()) {
            log.delete()
        }
    }
}
