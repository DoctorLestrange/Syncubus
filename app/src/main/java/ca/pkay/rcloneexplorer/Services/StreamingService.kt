package ca.pkay.rcloneexplorer.Services

import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.BroadcastReceivers.ServeCancelAction
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.NotificationUtils
import ca.pkay.rcloneexplorer.util.SyncLog
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class StreamingService : Service() {
    private lateinit var rclone: Rclone
    private val sessionSeq = AtomicInteger(0)

    override fun onCreate() {
        super.onCreate()
        setNotificationChannel()
        rclone = Rclone(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val servePath = intent.getStringExtra(SERVE_PATH_ARG)
        @Suppress("DEPRECATION")
        val remote = intent.getParcelableExtra<RemoteItem>(REMOTE_ARG)
        val clientSessionId = intent.getLongExtra(EXTRA_SESSION_ID, 0L)
        if (clientSessionId != 0L && cancelledSessions.remove(clientSessionId) == true) {
            FLog.d(TAG, "onStartCommand: session %d already cancelled before service started", clientSessionId)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (remote == null || VaultManager.isLocked(this)) {
            FLog.e(TAG, "onStartCommand: missing remote argument or vault locked")
            if (clientSessionId != 0L) {
                lastFailureRef.set(FailureInfo(clientSessionId, "Vault is locked or remote is missing"))
            }
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val showNotificationText = intent.getBooleanExtra(SHOW_NOTIFICATION_TEXT, false)
        val optimizeForStreaming = intent.getBooleanExtra(EXTRA_OPTIMIZE_STREAMING, !showNotificationText)
        val protocol = intent.getIntExtra(SERVE_PROTOCOL, SERVE_HTTP)
        val port = intent.getIntExtra(SERVE_PORT, 8080)
        val allowRemoteAccess = intent.getBooleanExtra(ALLOW_REMOTE_ACCESS, false)
        val authenticationUsername = intent.getStringExtra(AUTHENTICATION_USERNAME)
        val authenticationPassword = intent.getStringExtra(AUTHENTICATION_PASSWORD)
        val baseUrl = intent.getStringExtra(EXTRA_BASE_URL)

        val piFlags = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0) or
            PendingIntent.FLAG_UPDATE_CURRENT
        val foregroundIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(this, 0, foregroundIntent, piFlags)

        val cancelIntent = Intent(this, ServeCancelAction::class.java)
        val cancelPendingIntent = PendingIntent.getBroadcast(this, 0, cancelIntent, piFlags)

        val publicVersion = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_streaming)
            .setContentTitle(getString(R.string.streaming_service_notification_title))
            .setContentText(getString(R.string.notification_private_content))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_streaming)
            .setContentTitle(getString(R.string.streaming_service_notification_title))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(pendingIntent)
            .addAction(R.drawable.ic_cancel_download, getString(R.string.cancel), cancelPendingIntent)

        if (showNotificationText) {
            val safeBase = baseUrl?.takeIf { it.startsWith("/") } ?: ""
            val displayHost = if (allowRemoteAccess) "LAN" else "127.0.0.1"
            val fullUrl = when (protocol) {
                SERVE_HTTP, SERVE_WEBDAV -> "http://$displayHost:$port$safeBase"
                SERVE_FTP -> "ftp://$displayHost:$port"
                else -> "http://$displayHost:$port"
            }
            if (protocol == SERVE_HTTP) {
                val uri = Uri.parse("http://127.0.0.1:$port$safeBase")
                val webPageIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                    this.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                }
                val webPagePendingIntent = PendingIntent.getActivity(this, 1, webPageIntent, piFlags)
                builder.setContentIntent(webPagePendingIntent)
            }
            builder.setContentText(fullUrl)
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(fullUrl))
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(PERSISTENT_NOTIFICATION_ID, builder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(PERSISTENT_NOTIFICATION_ID, builder.build())
        }

        // Immediately terminate any previous serve process instead of queuing behind it.
        lastFailureRef.set(null)
        stopActiveProcess()
        val myInstanceSession = sessionSeq.incrementAndGet()
        val myGlobalSession = globalSessionSeq.incrementAndGet()

        Thread({
            val rcloneProtocol = when (protocol) {
                SERVE_FTP -> Rclone.SERVE_PROTOCOL_FTP
                SERVE_WEBDAV -> Rclone.SERVE_PROTOCOL_WEBDAV
                SERVE_DLNA -> Rclone.SERVE_PROTOCOL_DLNA
                else -> Rclone.SERVE_PROTOCOL_HTTP
            }
            val proc = rclone.serve(
                protocol = rcloneProtocol,
                port = port,
                allowRemoteAccess = allowRemoteAccess,
                user = authenticationUsername,
                password = authenticationPassword,
                remote = remote,
                servePath = servePath,
                baseUrl = baseUrl,
                optimizeForStreaming = optimizeForStreaming
            )
            if (proc == null) {
                val msg = "Failed to start rclone serve process"
                FLog.e(TAG, msg)
                SyncLog.error(applicationContext, "Streaming error", msg)
                if (clientSessionId != 0L && globalSessionSeq.get() == myGlobalSession) {
                    lastFailureRef.set(FailureInfo(clientSessionId, msg))
                }
                if (sessionSeq.get() == myInstanceSession) {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                    stopSelf(startId)
                }
                return@Thread
            }
            // Guard against a newer session or onDestroy() racing while rclone.serve() was spawning.
            val accepted = synchronized(processLock) {
                if (globalSessionSeq.get() != myGlobalSession ||
                    (clientSessionId != 0L && cancelledSessions.remove(clientSessionId) != null) ||
                    VaultManager.isLocked(applicationContext)
                ) {
                    false
                } else {
                    activeProcessRef.set(proc)
                    true
                }
            }
            if (!accepted) {
                try {
                    proc.destroy()
                } catch (_: Exception) {
                }
                if (sessionSeq.get() == myInstanceSession) {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                    stopSelf(startId)
                }
                return@Thread
            }
            drainStream(proc.inputStream)
            val errTail = StringBuffer()
            val errThread = drainErrorStream(proc.errorStream, errTail)
            try {
                val exit = proc.waitFor()
                errThread.join(500)
                if (exit != 0 && globalSessionSeq.get() == myGlobalSession) {
                    val trimmed = errTail.toString().trim()
                    val reason = trimmed.lineSequence().lastOrNull { it.isNotBlank() }
                        ?: "rclone serve exited with code $exit"
                    FLog.e(TAG, "rclone serve exited (%d): %s", exit, ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(trimmed))
                    if (!VaultManager.isLocked(applicationContext)) {
                        val safeErr = ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(if (trimmed.isNotEmpty()) trimmed else reason)
                        SyncLog.error(applicationContext, "Streaming failed (exit $exit)", safeErr)
                    }
                    if (clientSessionId != 0L) {
                        lastFailureRef.set(FailureInfo(clientSessionId, reason))
                    }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                FLog.d(TAG, "Streaming process wait interrupted")
                proc.destroy()
            } finally {
                activeProcessRef.compareAndSet(proc, null)
                if (sessionSeq.get() == myInstanceSession) {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                    stopSelf(startId)
                }
            }
        }, "rclone-streaming").apply {
            isDaemon = true
            start()
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        sessionSeq.incrementAndGet()
        globalSessionSeq.incrementAndGet()
        stopActiveProcess()
        super.onDestroy()
    }

    private fun setNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationUtils.createNotificationChannel(
                this,
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_LOW,
                getString(R.string.streaming_service_notification_channel_description)
            )
        }
    }

    data class FailureInfo(val sessionId: Long, val reason: String)

    companion object {
        private const val TAG = "StreamingService"
        const val SERVE_PATH_ARG = "ca.pkay.rcexplorer.streaming_service.arg1"
        const val REMOTE_ARG = "ca.pkay.rcexplorer.streaming_service.arg2"
        const val SHOW_NOTIFICATION_TEXT = "ca.pkay.rcexplorer.streaming_service.arg3"
        const val SERVE_PORT = "ca.pkay.rcexplorer.streaming_service.arg4"
        const val EXTRA_OPTIMIZE_STREAMING = "ca.pkay.rcexplorer.streaming_service.optimize"
        const val EXTRA_SESSION_ID = "ca.pkay.rcexplorer.streaming_service.session_id"
        const val EXTRA_BASE_URL = "ca.pkay.rcexplorer.streaming_service.base_url"
        const val SERVE_PROTOCOL = "ca.pkay.rcexplorer.serve_protocol"
        const val ALLOW_REMOTE_ACCESS = "ca.pkay.rcexplorer.allow_remote_access"
        const val AUTHENTICATION_USERNAME = "ca.pkay.rcexplorer.username"
        const val AUTHENTICATION_PASSWORD = "ca.pkay.rcexplorer.password"
        const val SERVE_HTTP = 11
        const val SERVE_WEBDAV = 12
        const val SERVE_FTP = 13
        const val SERVE_DLNA = 14
        private const val CHANNEL_ID = "ca.pkay.rcexplorer.streaming_channel"
        private const val CHANNEL_NAME = "Streaming service"
        private const val PERSISTENT_NOTIFICATION_ID = 179

        private val processLock = Any()
        private val activeProcessRef = AtomicReference<Process?>(null)
        private val lastFailureRef = AtomicReference<FailureInfo?>(null)
        private val globalSessionSeq = AtomicInteger(0)
        private val cancelledSessions = java.util.concurrent.ConcurrentHashMap<Long, Boolean>()

        fun markSessionCancelled(sessionId: Long) {
            if (sessionId == 0L) return
            if (cancelledSessions.size > 64) {
                cancelledSessions.clear()
            }
            cancelledSessions[sessionId] = java.lang.Boolean.TRUE
        }

        fun getFailureForSession(sessionId: Long): String? {
            val info = lastFailureRef.get() ?: return null
            return if (info.sessionId == sessionId) info.reason else null
        }

        fun stopActiveProcess() {
            val existing = synchronized(processLock) {
                globalSessionSeq.incrementAndGet()
                activeProcessRef.getAndSet(null)
            } ?: return
            try {
                existing.destroy()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    if (!existing.waitFor(300, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                        existing.destroyForcibly()
                    }
                }
            } catch (_: InterruptedException) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    existing.destroyForcibly()
                }
                Thread.currentThread().interrupt()
            } catch (_: Exception) {
            }
        }

        private fun drainStream(stream: InputStream) {
            Thread({
                val buf = ByteArray(4096)
                try {
                    stream.use { s ->
                        while (s.read(buf) != -1) {
                        }
                    }
                } catch (_: IOException) {
                }
            }, "rclone-stream-out").apply {
                isDaemon = true
                start()
            }
        }

        private fun drainErrorStream(stream: InputStream, tail: StringBuffer): Thread =
            Thread({
                try {
                    BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { br ->
                        var line: String?
                        while (br.readLine().also { line = it } != null) {
                            if (tail.length > 3500) {
                                tail.delete(0, tail.length - 1500)
                            }
                            tail.append(line).append('\n')
                        }
                    }
                } catch (_: IOException) {
                }
            }, "rclone-stream-err").apply {
                isDaemon = true
                start()
            }
    }
}
