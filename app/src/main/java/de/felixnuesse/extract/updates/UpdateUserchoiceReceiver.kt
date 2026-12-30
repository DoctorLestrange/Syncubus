package de.felixnuesse.extract.updates

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.preference.PreferenceManager
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import ca.pkay.rcloneexplorer.R
import de.felixnuesse.extract.extensions.tag
import de.felixnuesse.extract.notifications.AppUpdateNotification
import de.felixnuesse.extract.updates.workmanager.UpdateDownloadWorker
import de.felixnuesse.extract.updates.workmanager.UpdateWorker

class UpdateUserchoiceReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_IGNORE = "ACTION_IGNORE"
        const val ACTION_DOWNLOAD = "ACTION_DOWNLOAD"
        const val IGNORE_VERSION_EXTRA = "IGNORE_VERSION_EXTRA"
        const val EXTRA_VERSION = "EXTRA_VERSION"
        const val EXTRA_TAG_NAME = "EXTRA_TAG_NAME"
        const val EXTRA_APK_NAME = "EXTRA_APK_NAME"
        const val EXTRA_APK_URL = "EXTRA_APK_URL"
        const val EXTRA_CHECKSUMS_URL = "EXTRA_CHECKSUMS_URL"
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
                val rawVersion = intent.getStringExtra(EXTRA_VERSION)?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: preferenceManager.getString(versionKey, "")?.trim().orEmpty()
                if (rawVersion.isEmpty()) {
                    AppUpdateNotification(context).cancelNotification()
                    return
                }

                val cleanVersion = rawVersion.removePrefix("v").removePrefix("V")
                if (!cleanVersion.matches(Regex("^[A-Za-z0-9._-]+$")) || cleanVersion.contains("..")) {
                    Log.e(tag(), "Refusing invalid update version string: $rawVersion")
                    AppUpdateNotification(context).cancelNotification()
                    return
                }
                if (!UpdateWorker.isNewerVersion(ca.pkay.rcloneexplorer.BuildConfig.VERSION_NAME, cleanVersion)) {
                    Log.w(tag(), "Ignoring non-newer update version: $cleanVersion")
                    AppUpdateNotification(context).cancelNotification()
                    return
                }

                val tagName = (intent.getStringExtra(EXTRA_TAG_NAME)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: preferenceManager.getString(UpdateWorker.PREF_UPDATE_TAG_NAME, null)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: if (rawVersion.startsWith("v") || rawVersion.startsWith("V")) rawVersion else "v$cleanVersion")
                if (!tagName.matches(Regex("^[A-Za-z0-9._-]+$")) || tagName.contains("..")) {
                    Log.e(tag(), "Refusing invalid update tag string: $tagName")
                    AppUpdateNotification(context).cancelNotification()
                    return
                }

                val abi = Build.SUPPORTED_ABIS.firstOrNull { it in SUPPORTED_ABIS } ?: "universal"
                val apkName = intent.getStringExtra(EXTRA_APK_NAME)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: preferenceManager.getString(UpdateWorker.PREF_UPDATE_APK_NAME, null)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: "syncubus_v$cleanVersion-oss-$abi-release.apk"
                val apkUrl = intent.getStringExtra(EXTRA_APK_URL)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: preferenceManager.getString(UpdateWorker.PREF_UPDATE_APK_URL, null)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: "https://github.com/DoctorLestrange/Syncubus/releases/download/$tagName/$apkName"
                val checksumsUrl = intent.getStringExtra(EXTRA_CHECKSUMS_URL)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: preferenceManager.getString(UpdateWorker.PREF_UPDATE_CHECKSUMS_URL, null)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: "https://github.com/DoctorLestrange/Syncubus/releases/download/$tagName/SHA256SUMS.txt"
                if (!UpdateDownloadWorker.isAllowedDownloadUrl(apkUrl, allowRedirectCdn = false) ||
                    !UpdateDownloadWorker.isAllowedDownloadUrl(checksumsUrl, allowRedirectCdn = false)
                ) {
                    Log.e(tag(), "Refusing invalid update URLs")
                    AppUpdateNotification(context).cancelNotification()
                    return
                }

                AppUpdateNotification(context).cancelNotification()

                val data = Data.Builder()
                    .putString(UpdateDownloadWorker.KEY_VERSION, cleanVersion)
                    .putString(UpdateDownloadWorker.KEY_APK_NAME, apkName)
                    .putString(UpdateDownloadWorker.KEY_APK_URL, apkUrl)
                    .putString(UpdateDownloadWorker.KEY_CHECKSUMS_URL, checksumsUrl)
                    .build()
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val request = OneTimeWorkRequestBuilder<UpdateDownloadWorker>()
                    .setInputData(data)
                    .setConstraints(constraints)
                    .build()
                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    UpdateDownloadWorker.UNIQUE_WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    request
                )
            }
        }
    }
}
