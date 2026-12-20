package de.felixnuesse.extract.updates.workmanager

import android.content.Context
import android.util.Log
import androidx.preference.PreferenceManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.R
import de.felixnuesse.extract.extensions.tag
import de.felixnuesse.extract.notifications.AppUpdateNotification
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class UpdateWorker(private var mContext: Context, workerParams: WorkerParameters) :
    Worker(mContext, workerParams) {

    data class ReleaseInfo(val version: String, val releaseNotes: String)

    companion object {
        private const val LATEST_RELEASE_URL =
            "https://api.github.com/repos/DoctorLestrange/Syncubus/releases/latest"

        private val httpClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

        internal fun parseLatestRelease(json: String): ReleaseInfo? {
            val obj = JSONObject(json)
            if (obj.optBoolean("draft", false) || obj.optBoolean("prerelease", false)) {
                return null
            }
            val rawTag = obj.optString("tag_name", "").trim()
            if (rawTag.isEmpty()) {
                return null
            }
            val cleanVersion = rawTag.removePrefix("v").removePrefix("V").trim()
            if (cleanVersion.isEmpty()) {
                return null
            }
            val notes = if (obj.isNull("body")) "" else obj.optString("body", "")
            return ReleaseInfo(version = cleanVersion, releaseNotes = notes)
        }

        internal fun isNewerVersion(currentVersion: String, candidateVersion: String): Boolean {
            val currentParts = parseVersionParts(currentVersion) ?: return false
            val candidateParts = parseVersionParts(candidateVersion) ?: return false
            val maxLen = maxOf(currentParts.size, candidateParts.size)
            for (i in 0 until maxLen) {
                val cur = currentParts.getOrElse(i) { 0 }
                val cand = candidateParts.getOrElse(i) { 0 }
                if (cand != cur) {
                    return cand > cur
                }
            }
            return false
        }

        private fun parseVersionParts(version: String): List<Int>? {
            val normalized = version.trim()
                .removePrefix("v")
                .removePrefix("V")
                .substringBefore('-')
                .substringBefore('+')
                .trim()
            if (normalized.isEmpty()) {
                return null
            }
            val parts = normalized.split('.')
            val parsed = ArrayList<Int>(parts.size)
            for (part in parts) {
                val num = part.toIntOrNull() ?: return null
                if (num < 0) return null
                parsed.add(num)
            }
            return parsed
        }
    }

    private val preferenceManager = PreferenceManager.getDefaultSharedPreferences(mContext)

    private val checkForUpdates =
        preferenceManager.getBoolean(mContext.getString(R.string.pref_key_app_updates), false)
    private val ignoredVersion =
        preferenceManager.getString(mContext.getString(R.string.pref_key_app_update_dismiss_current_update), "") ?: ""

    override fun doWork(): Result {
        Log.d(tag(), "Checking for updates...")

        if (!checkForUpdates) {
            return Result.success()
        }

        val request = Request.Builder()
            .url(LATEST_RELEASE_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Syncubus/${BuildConfig.VERSION_NAME}")
            .build()

        return try {
            httpClient.newCall(request).execute().use { response ->
                when {
                    response.code == 404 -> {
                        Log.d(tag(), "No published release found yet.")
                        setFoundVersion(BuildConfig.VERSION_NAME)
                        Result.success()
                    }
                    response.code == 429 || response.code >= 500 -> {
                        Log.w(tag(), "Temporary HTTP ${response.code} checking updates; will retry.")
                        Result.retry()
                    }
                    !response.isSuccessful -> {
                        Log.e(tag(), "Update check failed with HTTP ${response.code}")
                        Result.failure()
                    }
                    else -> {
                        val body = response.body?.string().orEmpty()
                        val release = if (body.isBlank()) null else parseLatestRelease(body)
                        if (release == null || !isNewerVersion(BuildConfig.VERSION_NAME, release.version)) {
                            setFoundVersion(BuildConfig.VERSION_NAME)
                        } else {
                            Log.d(tag(), "Update found: ${release.version}")
                            setFoundVersion(release.version)
                            setChangelog(release.releaseNotes)
                            notifyIfRequired(release.version)
                        }
                        Result.success()
                    }
                }
            }
        } catch (e: IOException) {
            Log.e(tag(), "Network error checking for updates: ${e.message}")
            Result.retry()
        } catch (e: JSONException) {
            Log.e(tag(), "Invalid JSON returned by update endpoint", e)
            Result.failure()
        } catch (e: Exception) {
            Log.e(tag(), "Unexpected error during update check", e)
            Result.failure()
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
