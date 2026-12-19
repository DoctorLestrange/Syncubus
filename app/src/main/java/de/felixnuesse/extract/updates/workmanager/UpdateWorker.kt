package de.felixnuesse.extract.updates.workmanager

import android.content.Context
import android.util.Log
import androidx.preference.PreferenceManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.R
import com.sharkaboi.appupdatechecker.AppUpdateChecker
import com.sharkaboi.appupdatechecker.models.AppUpdateCheckerException
import com.sharkaboi.appupdatechecker.models.UpdateResult
import com.sharkaboi.appupdatechecker.sources.github.GithubTagSource
import com.sharkaboi.appupdatechecker.versions.DefaultStringVersionComparator
import com.sharkaboi.appupdatechecker.versions.VersionComparator
import de.felixnuesse.extract.extensions.tag
import de.felixnuesse.extract.notifications.AppUpdateNotification
import kotlinx.coroutines.runBlocking

class UpdateWorker(private var mContext: Context, workerParams: WorkerParameters) :
    Worker(mContext, workerParams) {

    private val preferenceManager = PreferenceManager.getDefaultSharedPreferences(mContext)

    private val checkForUpdates =
        preferenceManager.getBoolean(mContext.getString(R.string.pref_key_app_updates), false)
    private val ignoredVersion =
        preferenceManager.getString(mContext.getString(R.string.pref_key_app_update_dismiss_current_update), "") ?: ""
    private val lastFoundVersion =
        preferenceManager.getString(
            mContext.getString(R.string.pref_key_app_updates_found_update_for_version),
            BuildConfig.VERSION_NAME
        ) ?: BuildConfig.VERSION_NAME

    private val versionComparator = object : VersionComparator<String> {
        override fun isNewerVersion(currentVersion: String, newVersion: String): Boolean {
            return DefaultStringVersionComparator.isNewerVersion(
                currentVersion.removePrefix("v").substringBefore('-'),
                newVersion.removePrefix("v").substringBefore('-')
            )
        }
    }

    override fun doWork(): Result {
        Log.d(tag(), "Checking for updates...")

        if (!checkForUpdates) {
            return Result.success()
        }

        // Only notify about a cached version if it is actually newer than the installed build.
        if (versionComparator.isNewerVersion(BuildConfig.VERSION_NAME, lastFoundVersion)) {
            notifyIfRequired(lastFoundVersion)
            if (ignoredVersion != lastFoundVersion) {
                return Result.success()
            }
        }

        val source = GithubTagSource(
            ownerUsername = "DoctorLestrange",
            repoName = "Syncubus",
            currentVersion = BuildConfig.VERSION_NAME
        )
        source.setCustomVersionComparator(versionComparator)

        return try {
            val result = runBlocking {
                AppUpdateChecker(source).checkUpdate()
            }
            when (result) {
                UpdateResult.NoUpdate -> {
                    setFoundVersion(BuildConfig.VERSION_NAME)
                }
                is UpdateResult.UpdateAvailable<*> -> {
                    val latestVersion = result.versionDetails.latestVersion.toString()
                    Log.d(tag(), "Update found: $latestVersion")
                    setFoundVersion(latestVersion)
                    setChangelog(result.versionDetails.releaseNotes.toString())
                    notifyIfRequired(latestVersion)
                }
            }
            Result.success()
        } catch (t: Throwable) {
            when {
                t is AppUpdateCheckerException -> {
                    Log.e(tag(), "Update check error: ${t.message}")
                    Result.retry()
                }
                t is Exception -> {
                    Log.e(tag(), "Unexpected error during update check", t)
                    Result.failure()
                }
                else -> throw t
            }
        }
    }

    /**
     * Does not notify the user when the user skipped this update.
     */
    private fun notifyIfRequired(version: String) {
        if (ignoredVersion != version) {
            AppUpdateNotification(mContext).showNotification(version)
        } else {
            Log.d(tag(), "Hide version $version because it is ignored.")
        }
    }

    private fun setChangelog(changelog: String) {
        val key = mContext.getString(R.string.pref_key_app_updates_changelog)
        preferenceManager.edit().putString(key, changelog).apply()
    }

    fun getChangelog(): String {
        return preferenceManager.getString(mContext.getString(R.string.pref_key_app_updates_changelog), "") ?: ""
    }

    private fun setFoundVersion(version: String) {
        val key = mContext.getString(R.string.pref_key_app_updates_found_update_for_version)
        preferenceManager.edit().putString(key, version).apply()
    }
}
