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
    fun updateAndWait(context: Context, options: ArrayList<String>): Boolean {
        val rclone = Rclone(context)
        val process = rclone.configUpdate(options)
        return rcloneRun(process, context)
    }

    @JvmStatic
    fun setupAndWait(context: Context, options: ArrayList<String>): Boolean {
        val rclone = Rclone(context)
        val process = rclone.configCreate(options)
        return rcloneRun(process, context)
    }

    private fun rcloneRun(process: Process?, context: Context): Boolean {
        if (process == null) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                Toasty.error(context, context.getString(R.string.error_creating_remote), Toast.LENGTH_SHORT, true).show()
            }
            return false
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
        var exitCode = -1
        try {
            exitCode = process.waitFor()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            process.destroy()
        }
        try {
            errDrainer.join(500)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        if (exitCode != 0) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                Toasty.error(context, context.getString(R.string.error_creating_remote), Toast.LENGTH_SHORT, true).show()
            }
            return false
        } else {
            val synced = VaultManager.runIfUnlocked(context) {
                Rclone.invalidateConfigCache()
                VaultManager.syncRcloneConfToVault(context)
                true
            }
            if (synced && Looper.myLooper() == Looper.getMainLooper()) {
                Toasty.success(context, context.getString(R.string.remote_creation_success), Toast.LENGTH_SHORT, true).show()
            }
            return synced
        }
    }

    @JvmStatic
    fun enableSaf(context: Context) {
        // Store only the marker URL and placeholder auth in rclone.conf; live ephemeral loopback
        // port and CSPRNG password are injected per subprocess via RCLONE_CONFIG_LOCAL-SAF_* env vars.
        val options = arrayListOf(
            SafConstants.SAF_REMOTE_NAME,
            "webdav",
            "url",
            SafConstants.SAF_REMOTE_URL,
            "user",
            "dav",
            "pass",
            "ephemeral"
        )
        setupAndWait(context, options)
    }
}
