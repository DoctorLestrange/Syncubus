package de.felixnuesse.extract.updates

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.R
import de.felixnuesse.extract.extensions.tag
import de.felixnuesse.extract.notifications.AppUpdateNotification
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

class UpdateUserchoiceReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_IGNORE = "ACTION_IGNORE"
        const val ACTION_DOWNLOAD = "ACTION_DOWNLOAD"
        const val IGNORE_VERSION_EXTRA = "IGNORE_VERSION_EXTRA"
        private val SUPPORTED_ABIS = setOf("x86", "x86_64", "arm64-v8a", "armeabi-v7a")
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) {
            return
        }

        val preferenceManager = PreferenceManager.getDefaultSharedPreferences(context)
        when (intent.action) {
            ACTION_IGNORE -> {
                Log.d(tag(), "Ignore current update")
                val versionToIgnore = intent.getStringExtra(IGNORE_VERSION_EXTRA)
                if (!versionToIgnore.isNullOrBlank()) {
                    val key = context.getString(R.string.pref_key_app_update_dismiss_current_update)
                    preferenceManager.edit().putString(key, versionToIgnore).apply()
                }
                AppUpdateNotification(context).cancelNotification()
            }

            ACTION_DOWNLOAD -> {
                val versionKey = context.getString(R.string.pref_key_app_updates_found_update_for_version)
                val rawVersion = preferenceManager.getString(versionKey, "")?.trim().orEmpty()
                if (rawVersion.isEmpty()) {
                    AppUpdateNotification(context).cancelNotification()
                    return
                }

                val abi = Build.SUPPORTED_ABIS.firstOrNull { it in SUPPORTED_ABIS } ?: "universal"
                val cleanVersion = rawVersion.removePrefix("v")
                if (!cleanVersion.matches(Regex("^[A-Za-z0-9._-]+$"))) {
                    Log.e(tag(), "Refusing invalid update version string: $rawVersion")
                    AppUpdateNotification(context).cancelNotification()
                    return
                }
                val tagName = if (rawVersion.startsWith("v")) rawVersion else "v$cleanVersion"
                val fileName = "syncubus_v$cleanVersion-oss-$abi-release.apk"
                val downloadUrl =
                    "https://github.com/DoctorLestrange/Syncubus/releases/download/$tagName/$fileName"

                AppUpdateNotification(context).cancelNotification()
                val pendingResult = goAsync()
                val appContext = context.applicationContext
                Thread {
                    try {
                        downloadAndInstall(URL(downloadUrl), appContext, fileName)
                    } catch (e: Exception) {
                        Log.e(tag(), "Failed to download or launch update from $downloadUrl", e)
                    } finally {
                        pendingResult.finish()
                    }
                }.start()
            }
        }
    }

    private fun downloadAndInstall(url: URL, context: Context, fileName: String) {
        Log.d(tag(), "Download url: $url")
        val cacheDir = context.externalCacheDir ?: run {
            Log.e(tag(), "External cache directory unavailable")
            return
        }
        val target = File(cacheDir, fileName)
        if (!target.canonicalPath.startsWith(cacheDir.canonicalPath + File.separator)) {
            Log.e(tag(), "Refusing unsafe update target path: $fileName")
            return
        }
        var connection: HttpURLConnection? = null
        try {
            connection = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15_000
                readTimeout = 30_000
                connect()
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                Log.e(tag(), "Download failed with HTTP ${connection.responseCode}")
                return
            }
            connection.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    input.copyTo(output)
                }
            }
        } catch (e: Exception) {
            if (target.exists()) {
                target.delete()
            }
            throw e
        } finally {
            connection?.disconnect()
        }

        if (!target.exists() || target.length() == 0L) {
            Log.e(tag(), "Downloaded APK is missing or empty")
            target.delete()
            return
        }

        val fileUri = FileProvider.getUriForFile(
            context,
            BuildConfig.APPLICATION_ID + ".fileprovider",
            target
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            Log.w(tag(), "Install unknown apps permission not granted; APK saved to ${target.absolutePath}")
            return
        }

        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(fileUri, "application/vnd.android.package-archive")
            flags = Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            context.startActivity(installIntent)
        } catch (e: Exception) {
            Log.e(tag(), "Failed to launch APK installer", e)
        }
    }
}
