package ca.pkay.rcloneexplorer.RemoteConfig

import android.content.Context
import android.os.Environment
import android.os.Looper
import android.widget.Toast
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.security.VaultManager
import es.dmoral.toasty.Toasty
import io.github.x0b.safdav.SafAccessProvider
import io.github.x0b.safdav.file.SafConstants
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

object RemoteConfigHelper {

    @JvmStatic
    @Suppress("DEPRECATION")
    fun getRemotePath(path: String, selectedRemote: RemoteItem): String {
        return if (selectedRemote.isRemoteType(RemoteItem.LOCAL)) {
            if (path == "//${selectedRemote.name}") {
                "${Environment.getExternalStorageDirectory().absolutePath}/"
            } else {
                "${Environment.getExternalStorageDirectory().absolutePath}/$path"
            }
        } else {
            if (path == "//${selectedRemote.name}") {
                "${selectedRemote.name}:"
            } else {
                "${selectedRemote.name}:$path"
            }
        }
    }

    @JvmStatic
    fun updateAndWait(context: Context, options: ArrayList<String>) {
        val rclone = Rclone(context)
        val process = rclone.configUpdate(options)
        rcloneRun(process, context)
    }

    @JvmStatic
    fun setupAndWait(context: Context, options: ArrayList<String>) {
        val rclone = Rclone(context)
        val process = rclone.configCreate(options)
        rcloneRun(process, context)
    }

    private fun rcloneRun(process: Process?, context: Context) {
        if (process == null) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                Toasty.error(context, context.getString(R.string.error_creating_remote), Toast.LENGTH_SHORT, true).show()
            }
            return
        }
        val errDrainer = Thread {
            try {
                BufferedReader(InputStreamReader(process.errorStream, StandardCharsets.UTF_8)).use { err ->
                    while (err.readLine() != null) {
                    }
                }
            } catch (ignored: IOException) {
            }
        }.apply {
            isDaemon = true
            start()
        }
        try {
            BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { out ->
                while (out.readLine() != null) {
                }
            }
        } catch (ignored: IOException) {
        }
        var exitCode: Int
        while (true) {
            try {
                exitCode = process.waitFor()
                break
            } catch (e: InterruptedException) {
                try {
                    exitCode = process.exitValue()
                    break
                } catch (ignored: IllegalThreadStateException) {
                }
            }
        }
        try {
            errDrainer.join(500)
        } catch (ignored: InterruptedException) {
        }
        if (exitCode != 0) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                Toasty.error(context, context.getString(R.string.error_creating_remote), Toast.LENGTH_SHORT, true).show()
            }
        } else {
            VaultManager.syncRcloneConfToVault(context)
            if (Looper.myLooper() == Looper.getMainLooper()) {
                Toasty.success(context, context.getString(R.string.remote_creation_success), Toast.LENGTH_SHORT, true).show()
            }
        }
    }

    @JvmStatic
    fun enableSaf(context: Context) {
        val user = SafAccessProvider.getUser(context) ?: "dav"
        val pass = SafAccessProvider.getPassword(context) ?: ""
        val options = arrayListOf(
            SafConstants.SAF_REMOTE_NAME,
            "webdav",
            "url",
            SafConstants.SAF_REMOTE_URL,
            "user",
            user,
            "pass",
            pass
        )
        setupAndWait(context, options)
    }
}
