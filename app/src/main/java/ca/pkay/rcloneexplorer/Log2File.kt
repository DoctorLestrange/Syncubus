package ca.pkay.rcloneexplorer

import android.content.Context
import ca.pkay.rcloneexplorer.util.FLog
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class Log2File(context: Context) {
    private val appContext: Context = context.applicationContext

    fun log(message: String) {
        if (ca.pkay.rcloneexplorer.security.VaultManager.isLocked(appContext)) return
        val timestampMs = System.currentTimeMillis()
        val redacted = ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(message)
        executor.execute {
            if (ca.pkay.rcloneexplorer.security.VaultManager.isLocked(appContext)) return@execute
            try {
                var path = resolveLogDir(appContext)
                if (!path.exists() && !path.mkdirs()) {
                    cachedDir = null
                    path = File(appContext.filesDir, "logs").apply { mkdirs() }
                }
                val logFile = File(path, "log.txt")
                clearLogsIfTooBig(logFile)
                val logMessage = "${dateFormat.format(Date(timestampMs))} - $redacted\n"
                FileOutputStream(logFile, true).use { stream ->
                    stream.write(logMessage.toByteArray(StandardCharsets.UTF_8))
                }
            } catch (e: IOException) {
                cachedDir = null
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
        private val executor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "log2file-writer").apply { isDaemon = true }
        }
        // Only accessed on the single-thread executor above.
        private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

        @Volatile
        private var cachedDir: File? = null

        private fun resolveLogDir(appCtx: Context): File =
            cachedDir ?: File(appCtx.filesDir, "logs")
                .also { cachedDir = it }

        @JvmStatic
        fun wipeLogsSync(appCtx: Context) {
            val latch = java.util.concurrent.CountDownLatch(1)
            executor.execute {
                try {
                    val dir = File(appCtx.filesDir, "logs")
                    wipeDirSecurely(dir)
                    cachedDir = null
                } finally {
                    latch.countDown()
                }
            }
            try {
                latch.await(2L, java.util.concurrent.TimeUnit.SECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        private fun wipeDirSecurely(dir: File) {
            if (!dir.exists()) return
            dir.listFiles()?.forEach { child ->
                if (child.isDirectory) {
                    wipeDirSecurely(child)
                } else {
                    ca.pkay.rcloneexplorer.security.VaultCrypto.secureDelete(child)
                }
            }
            dir.delete()
        }
    }
}
