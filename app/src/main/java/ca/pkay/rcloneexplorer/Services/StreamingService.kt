@file:Suppress("DEPRECATION")

package ca.pkay.rcloneexplorer.Services

import android.app.IntentService
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.BroadcastReceivers.ServeCancelAction
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.NotificationUtils
import java.io.IOException
import java.io.InputStream

class StreamingService : IntentService("ca.pkay.rcexplorer.streamingservice") {
    private lateinit var rclone: Rclone

    @Volatile
    private var runningProcess: Process? = null

    override fun onCreate() {
        super.onCreate()
        setNotificationChannel()
        rclone = Rclone(this)
    }

    override fun onHandleIntent(intent: Intent?) {
        if (intent == null) return
        val servePath = intent.getStringExtra(SERVE_PATH_ARG)
        val remote = intent.getParcelableExtra<RemoteItem>(REMOTE_ARG)
        if (remote == null || VaultManager.isLocked(this)) {
            FLog.e(TAG, "onHandleIntent: missing remote argument or vault locked")
            return
        }
        val showNotificationText = intent.getBooleanExtra(SHOW_NOTIFICATION_TEXT, false)
        val protocol = intent.getIntExtra(SERVE_PROTOCOL, SERVE_HTTP)
        val port = intent.getIntExtra(SERVE_PORT, 8080)
        val allowRemoteAccess = intent.getBooleanExtra(ALLOW_REMOTE_ACCESS, false)
        val authenticationUsername = intent.getStringExtra(AUTHENTICATION_USERNAME)
        val authenticationPassword = intent.getStringExtra(AUTHENTICATION_PASSWORD)

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val foregroundIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(this, 0, foregroundIntent, flags)

        val cancelIntent = Intent(this, ServeCancelAction::class.java)
        val cancelPendingIntent = PendingIntent.getBroadcast(this, 0, cancelIntent, flags)

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_streaming)
            .setContentTitle(getString(R.string.streaming_service_notification_title))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .addAction(R.drawable.ic_cancel_download, getString(R.string.cancel), cancelPendingIntent)

        if (showNotificationText) {
            val uri = Uri.parse("http://127.0.0.1:$port")
            val webPageIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                this.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            val webPagePendingIntent = PendingIntent.getActivity(this, 0, webPageIntent, flags)
            builder.setContentIntent(webPagePendingIntent)
            builder.setContentText(getString(R.string.streaming_service_notification_content, port))
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(PERSISTENT_NOTIFICATION_ID, builder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(PERSISTENT_NOTIFICATION_ID, builder.build())
        }

        val rcloneProtocol = when (protocol) {
            SERVE_FTP -> Rclone.SERVE_PROTOCOL_FTP
            SERVE_WEBDAV -> Rclone.SERVE_PROTOCOL_WEBDAV
            SERVE_DLNA -> Rclone.SERVE_PROTOCOL_DLNA
            else -> Rclone.SERVE_PROTOCOL_HTTP
        }
        val proc = rclone.serve(
            rcloneProtocol,
            port,
            allowRemoteAccess,
            authenticationUsername,
            authenticationPassword,
            remote,
            servePath
        )
        runningProcess = proc

        if (proc != null) {
            drainStream(proc.inputStream)
            drainStream(proc.errorStream)
            try {
                proc.waitFor()
            } catch (e: InterruptedException) {
                FLog.e(TAG, "onHandleIntent: error waiting for process", e)
                proc.destroy()
            } catch (e: IllegalThreadStateException) {
                FLog.e(TAG, "onHandleIntent: process still running", e)
            }
        }

        stopForeground(true)
    }

    override fun onDestroy() {
        super.onDestroy()
        runningProcess?.destroy()
    }

    private fun setNotificationChannel() {
        NotificationUtils.createNotificationChannel(
            this,
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_LOW,
            getString(R.string.streaming_service_notification_channel_description)
        )
    }

    companion object {
        private const val TAG = "StreamingService"
        const val SERVE_PATH_ARG = "ca.pkay.rcexplorer.streaming_service.arg1"
        const val REMOTE_ARG = "ca.pkay.rcexplorer.streaming_service.arg2"
        const val SHOW_NOTIFICATION_TEXT = "ca.pkay.rcexplorer.streaming_service.arg3"
        const val SERVE_PORT = "ca.pkay.rcexplorer.streaming_service.arg4"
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

        private fun drainStream(stream: InputStream) {
            Thread {
                val buf = ByteArray(4096)
                try {
                    while (stream.read(buf) != -1) {
                    }
                } catch (ignored: IOException) {
                }
            }.apply {
                isDaemon = true
                start()
            }
        }
    }
}
