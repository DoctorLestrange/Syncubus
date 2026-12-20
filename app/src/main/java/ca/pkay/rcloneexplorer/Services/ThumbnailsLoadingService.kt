@file:Suppress("DEPRECATION")

package ca.pkay.rcloneexplorer.Services

import android.app.IntentService
import android.content.Intent
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.FLog
import java.io.IOException

class ThumbnailsLoadingService : IntentService("ca.pkay.rcexplorer.ThumbnailLoadingService") {
    private lateinit var rclone: Rclone

    @Volatile
    private var process: Process? = null

    override fun onCreate() {
        super.onCreate()
        rclone = Rclone(this)
    }

    override fun onHandleIntent(intent: Intent?) {
        if (intent == null || VaultManager.isLocked(this)) {
            return
        }
        val remote = intent.getParcelableExtra<RemoteItem>(REMOTE_ARG)
        val rawHiddenPath = intent.getStringExtra(HIDDEN_PATH)
        if (remote == null || rawHiddenPath.isNullOrEmpty()) {
            FLog.e(TAG, "onHandleIntent: missing remote or hidden path argument")
            return
        }
        val hiddenPath = "/$rawHiddenPath/${remote.name}"
        val serverPort = intent.getIntExtra(SERVER_PORT, 29179)
        FLog.d(TAG, "onHandleIntent: hiddenPath=%s", hiddenPath)
        val started = rclone.serve(
            Rclone.SERVE_PROTOCOL_HTTP,
            serverPort,
            false,
            null,
            null,
            remote,
            "",
            hiddenPath
        )
        process = started
        if (started != null) {
            Thread {
                val buf = ByteArray(4096)
                try {
                    while (started.inputStream.read(buf) != -1) {
                    }
                } catch (ignored: IOException) {
                }
            }.apply {
                isDaemon = true
                start()
            }
            try {
                if (PreferenceManager.getDefaultSharedPreferences(this)
                        .getBoolean(getString(R.string.pref_key_logs), false)
                ) {
                    Thread { rclone.logErrorOutput(started) }.apply {
                        isDaemon = true
                        start()
                    }
                } else {
                    Thread {
                        val buf = ByteArray(4096)
                        try {
                            while (started.errorStream.read(buf) != -1) {
                            }
                        } catch (ignored: IOException) {
                        }
                    }.apply {
                        isDaemon = true
                        start()
                    }
                }
                started.waitFor()
            } catch (e: InterruptedException) {
                FLog.e(TAG, "onHandleIntent: error waiting for process", e)
                started.destroy()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        process?.destroy()
    }

    companion object {
        private const val TAG = "ThumbnailsLoadingSvc"
        const val REMOTE_ARG = "ca.pkay.rcexplorer.ThumbnailsLoadingService.REMOTE_ARG"
        const val HIDDEN_PATH = "ca.pkay.rcexplorer.ThumbnailsLoadingService.HIDDEN_PATH"
        const val SERVER_PORT = "ca.pkay.rcexplorer.ThumbnailsLoadingService.PORT"
    }
}
