package ca.pkay.rcloneexplorer

import android.annotation.SuppressLint
import android.content.Context
import ca.pkay.rcloneexplorer.util.FLog
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.concurrent.Executors

class Log2File(private val context: Context) {

    fun log(message: String) {
        val path = context.getExternalFilesDir("logs") ?: File(context.filesDir, "logs")
        if (!path.exists()) {
            path.mkdirs()
        }
        val logFile = File(path, "log.txt")

        clearLogsIfTooBig(logFile)

        @SuppressLint("SimpleDateFormat")
        val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss")
        val currentDateTime = dateFormat.format(Date())
        val logMessage = "$currentDateTime - $message\n"

        executor.execute {
            try {
                FileOutputStream(logFile, true).use { stream ->
                    stream.write(logMessage.toByteArray())
                }
            } catch (e: IOException) {
                FLog.e(TAG, "Could not write log file", e)
            }
        }
    }

    private fun clearLogsIfTooBig(logFile: File) {
        val fileSizeKb = logFile.length() / 1024L
        if (fileSizeKb > 10_000L) {
            logFile.delete()
        }
    }

    companion object {
        private const val TAG = "Log2File"
        private val executor = Executors.newSingleThreadExecutor()
    }
}
