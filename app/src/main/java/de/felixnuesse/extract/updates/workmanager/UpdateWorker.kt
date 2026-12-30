package de.felixnuesse.extract.updates.workmanager

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.preference.PreferenceManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.R
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.ObjectMapper
import de.felixnuesse.extract.extensions.tag
import de.felixnuesse.extract.notifications.AppUpdateNotification
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

class UpdateWorker(private var mContext: Context, workerParams: WorkerParameters) :
    Worker(mContext, workerParams) {

    data class ReleaseInfo(
        val version: String,
        val tagName: String,
        val releaseNotes: String,
        val apkName: String? = null,
        val apkUrl: String? = null,
        val checksumsUrl: String? = null
    )

    private data class ParsedVersion(
        val core: List<Int>,
        val prerelease: List<String>
    )

    companion object {
        private const val LATEST_RELEASE_URL =
            "https://api.github.com/repos/DoctorLestrange/Syncubus/releases/latest"
        private val SUPPORTED_ABIS = setOf("x86", "x86_64", "arm64-v8a", "armeabi-v7a")

        const val PREF_UPDATE_TAG_NAME = "pref_key_app_updates_tag_name"
        const val PREF_UPDATE_APK_NAME = "pref_key_app_updates_apk_name"
        const val PREF_UPDATE_APK_URL = "pref_key_app_updates_apk_url"
        const val PREF_UPDATE_CHECKSUMS_URL = "pref_key_app_updates_checksums_url"

        private val jsonMapper = ObjectMapper()

        private val httpClient: OkHttpClient by lazy {
            ca.pkay.rcloneexplorer.util.SharedHttpClient.base.newBuilder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .build()
        }

        @JvmStatic
        fun getChangelog(context: Context): String {
            val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
            val key = context.getString(R.string.pref_key_app_updates_changelog)
            return prefs.getString(key, "") ?: ""
        }

        internal fun parseLatestRelease(json: String, preferredAbi: String? = null): ReleaseInfo? {
            val root = jsonMapper.readTree(json) ?: return null
            if (!root.isObject) return null
            if (root.path("draft").asBoolean(false) || root.path("prerelease").asBoolean(false)) {
                return null
            }
            val rawTag = root.path("tag_name").asText("").trim()
            if (rawTag.isEmpty()) {
                return null
            }
            val cleanVersion = rawTag.removePrefix("v").removePrefix("V").trim()
            if (cleanVersion.isEmpty() || !cleanVersion.matches(Regex("^[A-Za-z0-9._-]+$")) || cleanVersion.contains("..")) {
                return null
            }
            val bodyNode = root.path("body")
            val notes = if (bodyNode.isMissingNode || bodyNode.isNull) "" else bodyNode.asText("")

            var abiApkName: String? = null
            var abiApkUrl: String? = null
            var universalApkName: String? = null
            var universalApkUrl: String? = null
            var checksumsUrl: String? = null

            val assets = root.path("assets")
            if (assets.isArray) {
                for (asset in assets) {
                    val name = asset.path("name").asText("").trim()
                    val url = asset.path("browser_download_url").asText("").trim()
                    if (name.isEmpty() || !UpdateDownloadWorker.isAllowedDownloadUrl(url, allowRedirectCdn = false)) continue

                    when {
                        name == "SHA256SUMS.txt" -> {
                            if (checksumsUrl != null) return null
                            checksumsUrl = url
                        }
                        preferredAbi != null && name.endsWith("-$preferredAbi-release.apk") -> {
                            if (abiApkName != null) return null
                            abiApkName = name
                            abiApkUrl = url
                        }
                        name.endsWith("-universal-release.apk") -> {
                            if (universalApkName != null) return null
                            universalApkName = name
                            universalApkUrl = url
                        }
                    }
                }
            }

            val resolvedApkUrl = abiApkUrl ?: universalApkUrl
            if (checksumsUrl == null || resolvedApkUrl == null) {
                return null
            }
            return ReleaseInfo(
                version = cleanVersion,
                tagName = rawTag,
                releaseNotes = notes,
                apkName = abiApkName ?: universalApkName,
                apkUrl = resolvedApkUrl,
                checksumsUrl = checksumsUrl
            )
        }

        internal fun isNewerVersion(currentVersion: String, candidateVersion: String): Boolean {
            val current = parseVersion(currentVersion) ?: return false
            val candidate = parseVersion(candidateVersion) ?: return false
            val maxLen = maxOf(current.core.size, candidate.core.size)
            for (i in 0 until maxLen) {
                val cur = current.core.getOrElse(i) { 0 }
                val cand = candidate.core.getOrElse(i) { 0 }
                if (cand != cur) {
                    return cand > cur
                }
            }
            // Preserve existing debug-suffix convention: e.g. 0.2.0-DEBUG is not older than v0.2.0.
            if (current.prerelease.size == 1 &&
                current.prerelease[0].equals("debug", ignoreCase = true) &&
                candidate.prerelease.isEmpty()
            ) {
                return false
            }
            if (current.prerelease.isEmpty() && candidate.prerelease.isEmpty()) {
                return false
            }
            if (current.prerelease.isNotEmpty() && candidate.prerelease.isEmpty()) {
                return true
            }
            if (current.prerelease.isEmpty() && candidate.prerelease.isNotEmpty()) {
                return false
            }
            return comparePrerelease(candidate.prerelease, current.prerelease) > 0
        }

        private fun comparePrerelease(a: List<String>, b: List<String>): Int {
            val minSize = minOf(a.size, b.size)
            for (i in 0 until minSize) {
                val ai = a[i]
                val bi = b[i]
                if (ai == bi) continue
                val an = ai.toIntOrNull()
                val bn = bi.toIntOrNull()
                return when {
                    an != null && bn != null -> an.compareTo(bn)
                    an != null -> -1 // numeric identifiers have lower precedence than non-numeric
                    bn != null -> 1
                    else -> ai.compareTo(bi, ignoreCase = true)
                }
            }
            return a.size.compareTo(b.size)
        }

        private fun parseVersion(version: String): ParsedVersion? {
            val withoutBuild = version.trim()
                .removePrefix("v")
                .removePrefix("V")
                .substringBefore('+')
                .trim()
            if (withoutBuild.isEmpty()) {
                return null
            }
            val coreStr = withoutBuild.substringBefore('-').trim()
            if (coreStr.isEmpty()) {
                return null
            }
            val parts = coreStr.split('.')
            val core = ArrayList<Int>(parts.size)
            for (part in parts) {
                val num = part.toIntOrNull() ?: return null
                if (num < 0) return null
                core.add(num)
            }
            val prerelease = if (withoutBuild.contains('-')) {
                withoutBuild.substringAfter('-').split('.').filter { it.isNotEmpty() }
            } else {
                emptyList()
            }
            return ParsedVersion(core = core, prerelease = prerelease)
        }

        internal fun shouldRetryHttpStatus(code: Int, rateLimitRemaining: String?, retryAfter: String?): Boolean {
            if (code == 429 || code >= 500) return true
            if (code == 403 && (rateLimitRemaining == "0" || !retryAfter.isNullOrBlank())) return true
            return false
        }
    }

    private val preferenceManager = PreferenceManager.getDefaultSharedPreferences(mContext)

    private val checkForUpdates =
        preferenceManager.getBoolean(mContext.getString(R.string.pref_key_app_updates), false)
    private val ignoredVersion =
        preferenceManager.getString(mContext.getString(R.string.pref_key_app_update_dismiss_current_update), "") ?: ""

    override fun doWork(): Result {
        Log.d(tag(), "Checking for updates...")

        if (!checkForUpdates || de.felixnuesse.extract.updates.UpdateChecker(mContext).isManagedInstallation()) {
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
                        clearPendingUpdate()
                        Result.success()
                    }
                    shouldRetryHttpStatus(
                        response.code,
                        response.header("X-RateLimit-Remaining"),
                        response.header("Retry-After")
                    ) -> {
                        if (runAttemptCount < 3) {
                            Log.w(tag(), "Temporary HTTP ${response.code} checking updates; retry attempt ${runAttemptCount + 1}.")
                            Result.retry()
                        } else {
                            Log.e(tag(), "Update check failed with HTTP ${response.code} after max retries.")
                            Result.failure()
                        }
                    }
                    !response.isSuccessful -> {
                        Log.e(tag(), "Update check failed with HTTP ${response.code}")
                        Result.failure()
                    }
                    else -> {
                        val respBody = response.body
                        val body = if (respBody != null) {
                            if (respBody.contentLength() > 2L * 1024L * 1024L) {
                                throw IOException("Release metadata unexpectedly large")
                            }
                            respBody.byteStream().use { ins ->
                                UpdateDownloadWorker.readUtf8Capped(ins, 2L * 1024L * 1024L)
                            }
                        } else {
                            ""
                        }
                        val abi = Build.SUPPORTED_ABIS.firstOrNull { it in SUPPORTED_ABIS } ?: "universal"
                        val release = if (body.isBlank()) null else parseLatestRelease(body, abi)
                        if (release == null || !isNewerVersion(BuildConfig.VERSION_NAME, release.version)) {
                            clearPendingUpdate()
                        } else {
                            Log.d(tag(), "Update found: ${release.version}")
                            savePendingUpdate(release)
                            notifyIfRequired(release)
                        }
                        Result.success()
                    }
                }
            }
        } catch (e: JsonProcessingException) {
            Log.e(tag(), "Invalid JSON returned by update endpoint", e)
            Result.failure()
        } catch (e: IOException) {
            Log.e(tag(), "Network error checking for updates: ${e.message}")
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        } catch (e: Exception) {
            Log.e(tag(), "Unexpected error during update check", e)
            Result.failure()
        }
    }

    /**
     * Does not notify the user when the user skipped this update.
     */
    private fun notifyIfRequired(release: ReleaseInfo) {
        if (ignoredVersion != release.version) {
            AppUpdateNotification(mContext).showNotification(
                version = release.version,
                tagName = release.tagName,
                apkName = release.apkName,
                apkUrl = release.apkUrl,
                checksumsUrl = release.checksumsUrl
            )
        } else {
            Log.d(tag(), "Hide version ${release.version} because it is ignored.")
        }
    }

    private fun savePendingUpdate(release: ReleaseInfo) {
        val versionKey = mContext.getString(R.string.pref_key_app_updates_found_update_for_version)
        val changelogKey = mContext.getString(R.string.pref_key_app_updates_changelog)
        preferenceManager.edit()
            .putString(versionKey, release.version)
            .putString(changelogKey, release.releaseNotes)
            .putString(PREF_UPDATE_TAG_NAME, release.tagName)
            .putString(PREF_UPDATE_APK_NAME, release.apkName)
            .putString(PREF_UPDATE_APK_URL, release.apkUrl)
            .putString(PREF_UPDATE_CHECKSUMS_URL, release.checksumsUrl)
            .apply()
    }

    private fun clearPendingUpdate() {
        val versionKey = mContext.getString(R.string.pref_key_app_updates_found_update_for_version)
        val changelogKey = mContext.getString(R.string.pref_key_app_updates_changelog)
        preferenceManager.edit()
            .putString(versionKey, BuildConfig.VERSION_NAME)
            .remove(changelogKey)
            .remove(PREF_UPDATE_TAG_NAME)
            .remove(PREF_UPDATE_APK_NAME)
            .remove(PREF_UPDATE_APK_URL)
            .remove(PREF_UPDATE_CHECKSUMS_URL)
            .apply()
        AppUpdateNotification(mContext).cancelNotification()
    }

    fun getChangelog(): String = getChangelog(mContext)
}
