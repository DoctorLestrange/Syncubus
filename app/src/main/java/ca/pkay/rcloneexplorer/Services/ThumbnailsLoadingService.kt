package ca.pkay.rcloneexplorer.Services

import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.FLog
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class ThumbnailsLoadingService : Service() {
    private lateinit var rclone: Rclone
    private val sessionSeq = AtomicInteger(0)

    @Volatile
    private var destroyed = false

    override fun onCreate() {
        super.onCreate()
        destroyed = false
        rclone = Rclone(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || VaultManager.isLocked(this)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        @Suppress("DEPRECATION")
        val remote = intent.getParcelableExtra<RemoteItem>(REMOTE_ARG)
        val rawHiddenPath = intent.getStringExtra(HIDDEN_PATH)
        if (remote == null || rawHiddenPath.isNullOrEmpty()) {
            FLog.e(TAG, "onStartCommand: missing remote or hidden path argument")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val encodedRemote = android.net.Uri.encode(remote.name)
        val hiddenPath = "/$rawHiddenPath/$encodedRemote"
        val serverPort = intent.getIntExtra(SERVER_PORT, 29179)

        // Immediately stop any previous thumbnail server instead of stalling behind IntentService queue.
        stopActiveProcess()
        val mySession = sessionSeq.incrementAndGet()
        val loggingEnabled = PreferenceManager.getDefaultSharedPreferences(this)
            .getBoolean(getString(R.string.pref_key_logs), false)

        Thread({
            val started = rclone.serve(
                Rclone.SERVE_PROTOCOL_HTTP,
                serverPort,
                false,
                null,
                null,
                remote,
                "",
                hiddenPath,
                optimizeForStreaming = true
            )
            if (started == null) {
                if (sessionSeq.get() == mySession) stopSelf(startId)
                return@Thread
            }
            val accepted = synchronized(processLock) {
                if (destroyed || sessionSeq.get() != mySession || VaultManager.isLocked(applicationContext)) {
                    false
                } else {
                    activeProcessRef.set(started)
                    true
                }
            }
            if (!accepted) {
                try {
                    started.destroy()
                } catch (_: Exception) {
                }
                if (sessionSeq.get() == mySession) stopSelf(startId)
                return@Thread
            }
            val outThread = Thread({
                val buf = ByteArray(4096)
                try {
                    started.inputStream.use { s ->
                        while (s.read(buf) != -1) {
                        }
                    }
                } catch (_: IOException) {
                }
            }, "rclone-thumb-out").apply {
                isDaemon = true
                start()
            }
            val errThread = if (loggingEnabled) {
                Thread({ rclone.logErrorOutput(started) }, "rclone-thumb-err").apply {
                    isDaemon = true
                    start()
                }
            } else {
                Thread({
                    val buf = ByteArray(4096)
                    try {
                        started.errorStream.use { s ->
                            while (s.read(buf) != -1) {
                            }
                        }
                    } catch (_: IOException) {
                    }
                }, "rclone-thumb-err").apply {
                    isDaemon = true
                    start()
                }
            }
            try {
                started.waitFor()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                started.destroy()
            } finally {
                try { outThread.join(300) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
                try { errThread.join(300) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
                activeProcessRef.compareAndSet(started, null)
                if (sessionSeq.get() == mySession) stopSelf(startId)
            }
        }, "rclone-thumbnails").apply {
            isDaemon = true
            start()
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        destroyed = true
        sessionSeq.incrementAndGet()
        stopActiveProcess()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "ThumbnailsLoadingSvc"
        const val REMOTE_ARG = "ca.pkay.rcexplorer.ThumbnailsLoadingService.REMOTE_ARG"
        const val HIDDEN_PATH = "ca.pkay.rcexplorer.ThumbnailsLoadingService.HIDDEN_PATH"
        const val SERVER_PORT = "ca.pkay.rcexplorer.ThumbnailsLoadingService.PORT"

        private val processLock = Any()
        private val activeProcessRef = AtomicReference<Process?>(null)

        fun stopActiveProcess() {
            val existing = synchronized(processLock) {
                activeProcessRef.getAndSet(null)
            } ?: return
            try {
                existing.destroy()
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    if (!existing.waitFor(300, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                        existing.destroyForcibly()
                    }
                }
            } catch (_: InterruptedException) {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    existing.destroyForcibly()
                }
                Thread.currentThread().interrupt()
            } catch (_: Exception) {
            }
        }
    }
}
