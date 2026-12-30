package de.felixnuesse.extract.updates.workmanager

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import androidx.work.Worker
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.BuildConfig
import de.felixnuesse.extract.extensions.tag
import de.felixnuesse.extract.notifications.AppUpdateNotification
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class UpdateDownloadWorker(
    private val appContext: Context,
    workerParams: WorkerParameters
) : Worker(appContext, workerParams) {

    companion object {
        const val KEY_VERSION = "update_version"
        const val KEY_APK_NAME = "update_apk_name"
        const val KEY_APK_URL = "update_apk_url"
        const val KEY_CHECKSUMS_URL = "update_checksums_url"
        const val UNIQUE_WORK_NAME = "syncubus_update_download"

        private const val MAX_REDIRECTS = 5
        private const val MAX_CHECKSUM_FILE_BYTES = 1024 * 1024L
        private const val MAX_APK_BYTES = 200L * 1024L * 1024L
        private const val GITHUB_RELEASE_PATH_PREFIX = "/doctorlestrange/syncubus/releases/download/"
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")
        private val APK_NAME_REGEX = Regex("^[A-Za-z0-9._-]+\\.apk$")
        private val HEX_CHARS = "0123456789abcdef".toCharArray()
        private val REDIRECT_ASSET_HOSTS = setOf(
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com"
        )

        private val httpClient: OkHttpClient by lazy {
            ca.pkay.rcloneexplorer.util.SharedHttpClient.base.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build()
        }

        internal fun toHex(bytes: ByteArray): String {
            val out = CharArray(bytes.size * 2)
            for (i in bytes.indices) {
                val v = bytes[i].toInt() and 0xFF
                out[i * 2] = HEX_CHARS[v ushr 4]
                out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
            }
            return String(out)
        }

        internal fun readUtf8Capped(input: java.io.InputStream, maxBytes: Long): String {
            val buffer = ByteArray(8 * 1024)
            val out = java.io.ByteArrayOutputStream()
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                total += read
                if (total > maxBytes) {
                    throw IOException("Checksum file unexpectedly large: >$maxBytes bytes")
                }
                out.write(buffer, 0, read)
            }
            return out.toString(Charsets.UTF_8.name())
        }

        internal fun isAllowedDownloadUrl(rawUrl: String): Boolean {
            return isAllowedDownloadUrl(rawUrl, allowRedirectCdn = true)
        }

        internal fun isAllowedDownloadUrl(rawUrl: String, allowRedirectCdn: Boolean): Boolean {
            val url = rawUrl.toHttpUrlOrNull() ?: return false
            if (!url.isHttps) return false
            val host = url.host.lowercase()
            return if (host == "github.com") {
                val path = url.encodedPath.lowercase()
                path.startsWith(GITHUB_RELEASE_PATH_PREFIX) && !path.contains("..")
            } else {
                allowRedirectCdn && host in REDIRECT_ASSET_HOSTS
            }
        }

        internal fun parseExpectedSha256(checksumsContent: String, targetFileName: String): String? {
            var matchedHash: String? = null
            for (rawLine in checksumsContent.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val parts = line.split(WHITESPACE_REGEX, limit = 2)
                if (parts.size < 2) continue
                val hash = parts[0].lowercase()
                val fileName = parts[1].trim().removePrefix("*").removePrefix("./")
                if (fileName == targetFileName && hash.matches(SHA256_REGEX)) {
                    // Reject duplicate entries to prevent parser confusion.
                    if (matchedHash != null) return null
                    matchedHash = hash
                }
            }
            return matchedHash
        }
    }

    override fun doWork(): Result {
        val version = inputData.getString(KEY_VERSION)?.trim().orEmpty()
        val apkName = inputData.getString(KEY_APK_NAME)?.trim().orEmpty()
        val apkUrl = inputData.getString(KEY_APK_URL)?.trim().orEmpty()
        val checksumsUrl = inputData.getString(KEY_CHECKSUMS_URL)?.trim().orEmpty()

        val notifier = AppUpdateNotification(appContext)
        if (version.isEmpty() || version.contains("..") || apkName.isEmpty() ||
            apkName.contains("..") || !apkName.matches(APK_NAME_REGEX) ||
            !isAllowedDownloadUrl(apkUrl, allowRedirectCdn = false) ||
            !isAllowedDownloadUrl(checksumsUrl, allowRedirectCdn = false)
        ) {
            Log.e(tag(), "Refusing invalid update download parameters for version=$version apk=$apkName")
            notifier.showDownloadFailedNotification(version.ifEmpty { "latest" })
            return Result.failure()
        }

        val updatesDir = File(appContext.cacheDir, "updates").apply { mkdirs() }
        val partFile = try {
            File.createTempFile("update-", ".part", updatesDir)
        } catch (e: IOException) {
            Log.e(tag(), "Could not create temp update file", e)
            notifier.showDownloadFailedNotification(version)
            return Result.failure()
        }
        val targetFile = File(updatesDir, apkName)
        val canonicalBase = try {
            updatesDir.canonicalPath + File.separator
        } catch (e: IOException) {
            Log.e(tag(), "Could not resolve updates cache directory", e)
            notifier.showDownloadFailedNotification(version)
            return Result.failure()
        }
        if (!partFile.canonicalPath.startsWith(canonicalBase) || !targetFile.canonicalPath.startsWith(canonicalBase)) {
            Log.e(tag(), "Refusing unsafe update target path: $apkName")
            notifier.showDownloadFailedNotification(version)
            return Result.failure()
        }

        return try {
            // 1. Fetch SHA256SUMS.txt first (fail-closed if unavailable or missing entry).
            val checksumsText = executeWithValidatedRedirects(checksumsUrl).use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("Checksum file HTTP ${resp.code}")
                }
                val body = resp.body ?: return@use ""
                val contentLen = body.contentLength()
                if (contentLen > MAX_CHECKSUM_FILE_BYTES) {
                    throw IOException("Checksum file unexpectedly large: $contentLen")
                }
                body.byteStream().use { input ->
                    readUtf8Capped(input, MAX_CHECKSUM_FILE_BYTES)
                }
            }
            val expectedSha256 = parseExpectedSha256(checksumsText, apkName)
                ?: throw SecurityException("SHA-256 entry not found for $apkName in SHA256SUMS.txt")

            // 2. Download APK to internal cacheDir/updates/*.part and compute SHA-256 on the fly.
            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L
            executeWithValidatedRedirects(apkUrl).use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("APK download HTTP ${resp.code}")
                }
                val body = resp.body ?: throw IOException("Empty APK response body")
                val expectedLength = body.contentLength()
                if (expectedLength > MAX_APK_BYTES) {
                    throw IOException("APK unexpectedly large: $expectedLength bytes")
                }
                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            if (isStopped) {
                                throw IOException("Download cancelled")
                            }
                            val read = input.read(buffer)
                            if (read == -1) break
                            totalBytes += read
                            if (totalBytes > MAX_APK_BYTES) {
                                throw IOException("APK exceeded max allowed size: $MAX_APK_BYTES bytes")
                            }
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                        }
                        output.flush()
                        output.fd.sync()
                    }
                }
                if (totalBytes <= 0L || (expectedLength >= 0L && totalBytes != expectedLength)) {
                    throw IOException("Incomplete APK download ($totalBytes / $expectedLength bytes)")
                }
            }

            // 3. Verify SHA-256 checksum matches SHA256SUMS.txt.
            val actualSha256 = toHex(digest.digest())
            if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
                throw SecurityException("APK SHA-256 mismatch (expected $expectedSha256, got $actualSha256)")
            }

            // 4. Verify archive package name, versionName, and signing certificate match the installed app.
            verifyArchiveIdentity(partFile, version)

            if (isStopped) {
                partFile.delete()
                return Result.failure()
            }

            // 5. Atomically promote *.part to final APK and remove older cached APKs.
            if (targetFile.exists()) {
                targetFile.delete()
            }
            if (!partFile.renameTo(targetFile)) {
                throw IOException("Failed to rename downloaded APK into place")
            }
            updatesDir.listFiles()?.forEach { file ->
                if (file.name != targetFile.name && (file.name.endsWith(".apk") || file.name.endsWith(".part"))) {
                    file.delete()
                }
            }

            // 6. Post a "Ready to install" notification with a safe activity PendingIntent.
            val needsInstallPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !appContext.packageManager.canRequestPackageInstalls()
            val actionIntent = if (needsInstallPermission) {
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${BuildConfig.APPLICATION_ID}")
                ).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
            } else {
                val apkUri = FileProvider.getUriForFile(
                    appContext,
                    "${BuildConfig.APPLICATION_ID}.fileprovider",
                    targetFile
                )
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
                }
            }
            val pendingIntent = PendingIntent.getActivity(
                appContext,
                3,
                actionIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            notifier.showReadyToInstallNotification(version, pendingIntent, needsInstallPermission)
            Result.success()
        } catch (e: SecurityException) {
            partFile.delete()
            Log.e(tag(), "Security verification failed for update $version", e)
            notifier.showDownloadFailedNotification(version)
            Result.failure()
        } catch (e: IOException) {
            partFile.delete()
            Log.e(tag(), "I/O error downloading update $version: ${e.message}")
            if (runAttemptCount < 2 && !isStopped) {
                Result.retry()
            } else {
                notifier.showDownloadFailedNotification(version)
                Result.failure()
            }
        } catch (e: Exception) {
            partFile.delete()
            Log.e(tag(), "Unexpected error downloading update $version", e)
            notifier.showDownloadFailedNotification(version)
            Result.failure()
        }
    }

    private fun executeWithValidatedRedirects(initialUrl: String): Response {
        var currentUrl = initialUrl
        repeat(MAX_REDIRECTS + 1) { hop ->
            val allowCdn = hop > 0
            if (!isAllowedDownloadUrl(currentUrl, allowRedirectCdn = allowCdn)) {
                throw SecurityException("Blocked disallowed update URL: $currentUrl")
            }
            val request = Request.Builder()
                .url(currentUrl)
                .header("User-Agent", "Syncubus/${BuildConfig.VERSION_NAME}")
                .build()
            val response = httpClient.newCall(request).execute()
            if (response.isRedirect) {
                val location = response.header("Location")
                val nextUrl = if (location != null) {
                    response.request.url.resolve(location)?.toString()
                } else {
                    null
                }
                response.close()
                if (nextUrl.isNullOrBlank()) {
                    throw IOException("Redirect without valid Location header")
                }
                currentUrl = nextUrl
            } else {
                return response
            }
        }
        throw IOException("Too many redirects while downloading update")
    }

    private fun verifyArchiveIdentity(apkFile: File, expectedVersion: String) {
        val pm = appContext.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val archiveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
        } ?: throw SecurityException("Downloaded file is not a valid Android APK")
        if (archiveInfo.packageName != BuildConfig.APPLICATION_ID) {
            throw SecurityException("APK package mismatch: ${archiveInfo.packageName}")
        }
        val archiveVersionName = archiveInfo.versionName?.removePrefix("v")?.removePrefix("V")
        if (archiveVersionName.isNullOrBlank() || archiveVersionName != expectedVersion) {
            throw SecurityException("APK versionName missing or mismatch ($archiveVersionName != $expectedVersion)")
        }
        val installedInfo = pm.getPackageInfo(BuildConfig.APPLICATION_ID, flags)
        val archiveVersionCode = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(archiveInfo)
        val installedVersionCode = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(installedInfo)
        if (archiveVersionCode <= installedVersionCode) {
            throw SecurityException("APK versionCode rollback/equal blocked ($archiveVersionCode <= $installedVersionCode)")
        }
        val archiveSigners = extractSignerDigests(archiveInfo)
        val installedSigners = extractSignerDigests(installedInfo)
        if (archiveSigners.isEmpty() || archiveSigners != installedSigners) {
            throw SecurityException("APK signing certificate does not match installed app")
        }
    }

    private fun extractSignerDigests(info: android.content.pm.PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        } ?: return emptySet()
        val md = MessageDigest.getInstance("SHA-256")
        return signatures.map { sig ->
            md.reset()
            toHex(md.digest(sig.toByteArray()))
        }.toSet()
    }
}
