package ca.pkay.rcloneexplorer

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Looper
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Database.json.Exporter
import ca.pkay.rcloneexplorer.Database.json.SharedPreferencesBackup
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.rclone.Provider
import ca.pkay.rcloneexplorer.security.VaultCrypto
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.FLog
import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonToken
import es.dmoral.toasty.Toasty
import io.github.x0b.safdav.SafAccessProvider
import io.github.x0b.safdav.SafDAVServer
import io.github.x0b.safdav.file.SafConstants
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.InterruptedIOException
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.UnsupportedEncodingException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Arrays
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class Rclone(private val context: Context) {
    private val rclone: String = "${context.applicationInfo.nativeLibraryDir}/librclone.so"
    private val rcloneConf: String = "${context.filesDir.path}/rclone.conf"
    private val log2File: Log2File = Log2File(context)

    private fun createCommand(vararg args: String): Array<String> {
        val loggingEnabled = PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(context.getString(R.string.pref_key_logs), false)
        val command = ArrayList<String>(args.size + 4)
        command.add(rclone)
        command.add("--config")
        command.add(rcloneConf)
        if (loggingEnabled) {
            command.add("-v")
        }
        command.addAll(args)
        return command.toTypedArray()
    }

    private fun createCommandWithOptions(vararg args: String): Array<String> =
        createCommandWithOptions(args.toList())

    private fun createCommandWithOptions(args: List<String>): Array<String> {
        val loggingEnabled = PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(context.getString(R.string.pref_key_logs), false)
        val cachePath = context.cacheDir.absolutePath
        val command = ArrayList<String>(args.size + 8)
        command.add(rclone)
        command.add("--ask-password=false")
        command.add("--cache-chunk-path")
        command.add(cachePath)
        command.add("--cache-db-path")
        command.add(cachePath)
        command.add("--config")
        command.add(rcloneConf)
        if (loggingEnabled) {
            command.add("-v")
        }
        command.addAll(args)
        return command.toTypedArray()
    }

    @JvmOverloads
    fun getRcloneEnv(vararg overwriteOptions: String?, includeSafOverrides: Boolean = true): Array<String> {
        val environmentValues = ArrayList<String>()
        val pref = PreferenceManager.getDefaultSharedPreferences(context)

        val proxyEnabled = pref.getBoolean(context.getString(R.string.pref_key_use_proxy), false)
        if (proxyEnabled) {
            val rawNoProxy = pref.getString(context.getString(R.string.pref_key_no_proxy_hosts), "localhost,127.0.0.1,::1") ?: "localhost,127.0.0.1,::1"
            val noProxy = ensureNoProxyLoopback(rawNoProxy)
            val protocol = pref.getString(context.getString(R.string.pref_key_proxy_protocol), "http") ?: "http"
            val host = pref.getString(context.getString(R.string.pref_key_proxy_host), "localhost") ?: "localhost"
            val user = pref.getString(context.getString(R.string.pref_key_proxy_username), "") ?: ""
            val pass = pref.getString(context.getString(R.string.pref_key_proxy_password), "") ?: ""
            val port = pref.getInt(context.getString(R.string.pref_key_proxy_port), 8080)
            if (ca.pkay.rcloneexplorer.security.SecurityUtils.isValidProxyConfig(protocol, host, port)) {
                val auth = if ((user + pass).isNotEmpty()) {
                    try {
                        val encUser = URLEncoder.encode(user, "UTF-8").replace("+", "%20")
                        val encPass = URLEncoder.encode(pass, "UTF-8").replace("+", "%20")
                        "$encUser:$encPass@"
                    } catch (e: UnsupportedEncodingException) {
                        "$user:$pass@"
                    }
                } else {
                    ""
                }
                val hostFormatted = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
                val url = "${protocol.lowercase(Locale.ROOT)}://$auth$hostFormatted:$port"
                environmentValues.add("http_proxy=$url")
                environmentValues.add("https_proxy=$url")
                environmentValues.add("no_proxy=$noProxy")
            }
        }

        val tmpDir = context.cacheDir.absolutePath
        val filesDir = context.filesDir.absolutePath
        environmentValues.add("TMPDIR=$tmpDir")
        environmentValues.add("HOME=$filesDir")
        environmentValues.add("XDG_CONFIG_HOME=$filesDir")
        environmentValues.add("XDG_CACHE_HOME=$tmpDir")
        environmentValues.add("RCLONE_LOCAL_NO_SET_MODTIME=true")
        if (includeSafOverrides) {
            appendSafEnvOverrides(context, environmentValues)
        }

        for (overwrite in overwriteOptions) {
            if (overwrite == null) continue
            val eq = overwrite.indexOf('=')
            if (eq <= 0) continue
            val keyPrefix = overwrite.substring(0, eq + 1)
            environmentValues.removeAll { it.startsWith(keyPrefix) }
            environmentValues.add(overwrite)
        }
        return environmentValues.toTypedArray()
    }

    fun logErrorOutput(process: Process?) {
        if (process == null) return
        val isLoggingEnabled = PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(context.getString(R.string.pref_key_logs), false)
        val sb = if (isLoggingEnabled) StringBuilder(256) else null
        var truncated = false
        try {
            BufferedReader(InputStreamReader(process.errorStream, StandardCharsets.UTF_8), 8192).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    if (sb != null && sb.length < MAX_ERROR_LOG_CHARS) {
                        val remaining = MAX_ERROR_LOG_CHARS - sb.length
                        val text = line!!
                        if (text.length + 1 <= remaining) {
                            sb.append(text).append('\n')
                        } else {
                            sb.append(text, 0, (remaining - 1).coerceAtLeast(0)).append('\n')
                            truncated = true
                        }
                    } else if (sb != null) {
                        truncated = true
                    }
                }
            }
        } catch (iioe: InterruptedIOException) {
            FLog.i(TAG, "logErrorOutput: process died while reading. Log may be incomplete.")
        } catch (e: IOException) {
            if (e.message == "Stream closed") {
                FLog.d(TAG, "logErrorOutput: could not read stderr, process stream is already closed")
            } else {
                FLog.e(TAG, "logErrorOutput: ", e)
            }
            return
        }
        if (sb != null && sb.isNotEmpty()) {
            if (truncated) {
                sb.append("...[truncated]\n")
            }
            if (!ca.pkay.rcloneexplorer.security.VaultManager.isLocked(context)) {
                log2File.log(ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(sb.toString()))
            }
        }
    }

    private fun isRawLocal(remote: RemoteItem): Boolean {
        @Suppress("DEPRECATION")
        return remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isCrypt && !remote.isAlias && !remote.isCache)
    }

    private fun isPrivateAppPath(rawPath: String): Boolean {
        val trimmed = rawPath.trim()
        if (trimmed.startsWith(":")) return true
        val candidate = File(trimmed)
        val privateDirs = listOfNotNull(
            context.filesDir,
            context.noBackupFilesDir,
            File(context.applicationInfo.dataDir, "databases"),
            File(context.applicationInfo.dataDir, "shared_prefs")
        )
        return privateDirs.any { dir ->
            ca.pkay.rcloneexplorer.security.SecurityUtils.isPathInside(candidate, dir) ||
                ca.pkay.rcloneexplorer.security.SecurityUtils.isPathInside(dir, candidate)
        }
    }

    fun getDirectoryContent(remote: RemoteItem?, path: String?, startAtRoot: Boolean): List<FileItem>? {
        if (remote == null || path == null) return null
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remote.name)) return null
        if (path != "//${remote.name}" && !ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRelativePath(path)) return null
        var remoteAndPath = "${remote.name}:"
        if (startAtRoot) remoteAndPath += "/"
        if (isRawLocal(remote)) {
            remoteAndPath += "${getLocalRemotePathPrefix(remote, context)}/"
        }
        if (path != "//${remote.name}") {
            remoteAndPath += path
        }
        @Suppress("DEPRECATION")
        if (remote.isRemoteType(RemoteItem.SAFW) && safDAVServer?.isAlive != true) {
            try {
                safDAVServer = SafAccessProvider.getServer(context)
            } catch (e: IOException) {
                FLog.e(TAG, "Cannot connect to SAF DAV emulation server")
                return null
            }
        }

        @Suppress("DEPRECATION")
        val command = if (remote.isRemoteType(RemoteItem.LOCAL) || remote.isPathAlias) {
            createCommandWithOptions("--ignore-errors", "lsjson", "--", remoteAndPath)
        } else {
            createCommandWithOptions("lsjson", "--", remoteAndPath)
        }
        val env = getRcloneEnv()
        val errOutput = StringBuffer()
        var process: Process? = null
        var errDrainer: Thread? = null
        val fileItemList = ArrayList<FileItem>()
        val isRootListing = path == "//${remote.name}"
        try {
            FLog.d(TAG, "getDirectoryContent[ENV]: %s", Arrays.toString(redactEnv(env)))
            process = getRuntimeProcess(command, env)
            try {
                process.outputStream.close()
            } catch (_: IOException) {
            }
            errDrainer = startStderrDrainer(process, errOutput)

            BufferedInputStream(process.inputStream, 32 * 1024).use { stream ->
                lsjsonFactory.createParser(stream).use { parser ->
                    val firstToken = parser.nextToken()
                    if (firstToken == JsonToken.START_ARRAY) {
                        while (parser.nextToken() == JsonToken.START_OBJECT) {
                            var relPath = ""
                            var fileName = ""
                            var fileSize = -1L
                            var fileModTime = ""
                            var fileIsDir = false
                            var mimeType = "application/octet-stream"

                            while (true) {
                                val nextToken = parser.nextToken() ?: break
                                if (nextToken == JsonToken.END_OBJECT) break
                                if (nextToken != JsonToken.FIELD_NAME) continue
                                val field = parser.currentName ?: continue
                                val valToken = parser.nextToken() ?: break
                                if (valToken == JsonToken.START_OBJECT || valToken == JsonToken.START_ARRAY) {
                                    parser.skipChildren()
                                    continue
                                }
                                when (field) {
                                    "Path" -> relPath = parser.valueAsString ?: ""
                                    "Name" -> fileName = parser.valueAsString ?: ""
                                    "Size" -> fileSize = parser.getValueAsLong(-1L)
                                    "ModTime" -> fileModTime = parser.valueAsString ?: ""
                                    "IsDir" -> fileIsDir = parser.getValueAsBoolean(false)
                                    "MimeType" -> mimeType = parser.valueAsString ?: "application/octet-stream"
                                    else -> Unit
                                }
                            }
                            if (relPath.isEmpty() && fileName.isEmpty()) continue
                            if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRelativePath(relPath)) continue
                            val filePath = if (isRootListing) relPath else "$path/$relPath"
                            if (remote.isCrypt && !fileIsDir) {
                                val dot = fileName.lastIndexOf('.')
                                if (dot > 0 && dot < fileName.length - 1) {
                                    val extension = fileName.substring(dot + 1).lowercase(Locale.ROOT)
                                    MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)?.let { mimeType = it }
                                }
                            }
                            fileItemList.add(
                                FileItem(remote, filePath, fileName, fileSize, fileModTime, mimeType, fileIsDir, startAtRoot)
                            )
                        }
                    } else if (firstToken != null) {
                        FLog.e(TAG, "getDirectoryContent: unexpected JSON token %s", firstToken)
                        process.waitFor()
                        return null
                    }
                }
            }

            process.waitFor()
            try {
                errDrainer.join(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }

            @Suppress("DEPRECATION")
            if (process.exitValue() != 0 &&
                (process.exitValue() != 6 || !remote.isRemoteType(RemoteItem.LOCAL, RemoteItem.ALIAS))
            ) {
                val errText = ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(errOutput.toString().trim())
                FLog.e(TAG, "getDirectoryContent: exit %d: %s", process.exitValue(), errText)
                val prefs = PreferenceManager.getDefaultSharedPreferences(context)
                if (errText.isNotEmpty() && prefs.getBoolean(context.getString(R.string.pref_key_logs), false) && !VaultManager.isLocked(context)) {
                    log2File.log(errText)
                }
                return null
            }
        } catch (e: InterruptedException) {
            process?.destroy()
            Thread.currentThread().interrupt()
            FLog.d(TAG, "getDirectoryContent: Aborted refreshing folder")
            return null
        } catch (e: IOException) {
            process?.destroy()
            FLog.e(TAG, "getDirectoryContent: Could not get folder content", e)
            return null
        } finally {
            if (errDrainer != null && errDrainer.isAlive) {
                try {
                    errDrainer.join(500)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }
        return fileItemList
    }

    fun getRemotes(): List<RemoteItem> = getRemotesOrNull() ?: ArrayList()

    /**
     * Returns `null` on transient `config dump` failure so callers (like Favorites cleanup
     * and VCP reload) do not confuse errors with a legitimately empty remote config.
     */
    fun getRemotesOrNull(): List<RemoteItem>? {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val pinnedRemotes = sharedPreferences.getStringSet(
            context.getString(R.string.shared_preferences_pinned_remotes),
            emptySet()
        ).orEmpty()
        val favoriteRemotes = sharedPreferences.getStringSet(
            context.getString(R.string.shared_preferences_drawer_pinned_remotes),
            emptySet()
        ).orEmpty()

        val confFile = File(rcloneConf)
        val startGen: Long
        val confStamp = currentConfigStamp(confFile)
        val cachedTemplates = synchronized(configCacheLock) {
            startGen = configCacheGeneration
            if (confStamp != null && cachedRemoteStamp == confStamp && cachedRemoteTemplates != null) {
                cachedRemoteTemplates
            } else {
                null
            }
        }
        if (cachedTemplates != null) {
            return applyRemoteFlags(cachedTemplates, pinnedRemotes, favoriteRemotes)
        }

        val command = createCommand("config", "dump")
        val output = StringBuilder()
        val errOutput = StringBuffer()
        var process: Process? = null
        var errDrainer: Thread? = null
        val remotesJSON = try {
            process = getRuntimeProcess(command, getRcloneEnv(includeSafOverrides = false))
            try {
                process.outputStream.close()
            } catch (_: IOException) {
            }
            errDrainer = startStderrDrainer(process, errOutput)
            BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8), 8192).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    output.append(line)
                }
            }
            process.waitFor()
            try {
                errDrainer.join(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (process.exitValue() != 0) {
                FLog.e(TAG, "getRemotes: exit %d: %s", process.exitValue(), errOutput.toString().trim())
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    Toasty.error(context, context.getString(R.string.error_getting_remotes), Toast.LENGTH_SHORT, true).show()
                }
                return null
            }
            JSONObject(output.toString())
        } catch (e: IOException) {
            process?.destroy()
            FLog.e(TAG, "getRemotes: error retrieving remotes: %s", e, errOutput.toString().trim())
            return null
        } catch (e: InterruptedException) {
            process?.destroy()
            Thread.currentThread().interrupt()
            FLog.e(TAG, "getRemotes: error retrieving remotes: %s", e, errOutput.toString().trim())
            return null
        } catch (e: JSONException) {
            process?.destroy()
            FLog.e(TAG, "getRemotes: error retrieving remotes: %s", e, errOutput.toString().trim())
            return null
        } finally {
            if (errDrainer != null && errDrainer.isAlive) {
                try {
                    errDrainer.join(500)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }

        val templates = ArrayList<RemoteItem>()
        val iterator = remotesJSON.keys()
        while (iterator.hasNext()) {
            val key = iterator.next()
            try {
                val remoteJSON = remotesJSON.optJSONObject(key)
                    ?: JSONObject(remotesJSON.get(key).toString())
                var type = remoteJSON.optString("type")
                if (type.isBlank()) {
                    if (Looper.myLooper() == Looper.getMainLooper()) {
                        Toasty.error(context, context.resources.getString(R.string.error_retrieving_remote, key), Toast.LENGTH_SHORT, true).show()
                    }
                    continue
                }
                if (type == "webdav") {
                    val url = remoteJSON.optString("url")
                    if (url.startsWith(SafConstants.SAF_REMOTE_URL)) {
                        type = SafConstants.SAF_REMOTE_NAME
                    }
                }

                var newRemote: RemoteItem? = RemoteItem(key, type)
                if (type == "crypt" || type == "alias" || type == "cache" ||
                    type == "union" || type == "chunker" || type == "combine" ||
                    type == "compress" || type == "hasher"
                ) {
                    newRemote = getRemoteType(remotesJSON, newRemote!!, key, 8)
                    if (newRemote == null) {
                        if (Looper.myLooper() == Looper.getMainLooper()) {
                            Toasty.error(context, context.resources.getString(R.string.error_retrieving_remote, key), Toast.LENGTH_SHORT, true).show()
                        }
                        continue
                    }
                }

                templates.add(newRemote!!)
            } catch (e: JSONException) {
                FLog.e(TAG, "getRemotes: skipping malformed remote '%s'", e, key)
            }
        }

        if (confStamp != null) {
            synchronized(configCacheLock) {
                if (configCacheGeneration == startGen && currentConfigStamp(confFile) == confStamp) {
                    cachedRemoteStamp = confStamp
                    cachedRemoteTemplates = templates
                }
            }
        }
        return applyRemoteFlags(templates, pinnedRemotes, favoriteRemotes)
    }

    private fun applyRemoteFlags(
        templates: List<RemoteItem>,
        pinnedRemotes: Set<String>,
        favoriteRemotes: Set<String>
    ): List<RemoteItem> {
        val result = ArrayList<RemoteItem>(templates.size)
        for (src in templates) {
            val copy = RemoteItem(src.name, src.typeReadable)
            copy.setIsCrypt(src.isCrypt)
            copy.setIsAlias(src.isAlias)
            copy.setIsCache(src.isCache)
            copy.setIsPathAlias(src.isPathAlias)
            if (pinnedRemotes.contains(copy.name)) copy.pin(true)
            if (favoriteRemotes.contains(copy.name)) copy.setDrawerPinned(true)
            result.add(copy)
        }
        return result
    }

    fun getRemoteItemFromName(remoteName: String): RemoteItem? =
        getRemotes().firstOrNull { it.name == remoteName }

    @Throws(IOException::class)
    fun startRecursiveListingProcess(remote: RemoteItem, path: String, startAtRoot: Boolean): Process? {
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remote.name)) return null
        if (path.isNotEmpty() && path != "//${remote.name}" &&
            !ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRelativePath(path)
        ) {
            return null
        }
        var remoteAndPath = "${remote.name}:"
        if (startAtRoot) remoteAndPath += "/"
        if (isRawLocal(remote)) {
            remoteAndPath += "${getLocalRemotePathPrefix(remote, context)}/"
        }
        if (path.isNotEmpty() && path != "//${remote.name}") {
            remoteAndPath += path
        }
        @Suppress("DEPRECATION")
        if (remote.isRemoteType(RemoteItem.SAFW) && safDAVServer?.isAlive != true) {
            try {
                safDAVServer = SafAccessProvider.getServer(context)
            } catch (e: IOException) {
                FLog.e(TAG, "Cannot connect to SAF DAV emulation server", e)
                return null
            }
        }
        val command = createCommandWithOptions("--ignore-errors", "lsjson", "--recursive", "--", remoteAndPath)
        val env = getRcloneEnv()
        FLog.d(TAG, "startRecursiveListingProcess[ENV]: %s", Arrays.toString(redactEnv(env)))
        val process = getRuntimeProcess(command, env)
        try {
            process.outputStream.close()
        } catch (_: IOException) {
        }
        return process
    }

    private fun startStderrDrainer(process: Process, buffer: StringBuffer): Thread =
        Thread {
            try {
                BufferedReader(InputStreamReader(process.errorStream, StandardCharsets.UTF_8)).use { err ->
                    var line: String?
                    while (err.readLine().also { line = it } != null) {
                        if (buffer.length < 4096) {
                            buffer.append(line).append('\n')
                        }
                    }
                }
            } catch (ignored: IOException) {
            }
        }.apply {
            isDaemon = true
            start()
        }

    @Throws(IOException::class)
    private fun getRuntimeProcess(command: Array<String>, env: Array<String> = getRcloneEnv()): Process {
        val rcloneBinary = File(rclone)
        if (!rcloneBinary.exists() || !rcloneBinary.canExecute()) {
            FLog.e(TAG, "Error executing rclone: binary missing or not executable at %s", rclone)
            throw IOException("Error executing rclone: binary missing or not executable")
        }
        return Runtime.getRuntime().exec(command, env)
    }

    private fun getRemoteType(
        remotesJSON: JSONObject,
        remoteItem: RemoteItem,
        remoteName: String,
        maxDepth: Int
    ): RemoteItem? {
        val remoteJSON = remotesJSON.optJSONObject(remoteName) ?: return null
        try {
            val type = remoteJSON.optString("type")
            if (type.isBlank()) return null

            var recurse = true
            when (type) {
                "crypt" -> remoteItem.setIsCrypt(true)
                "alias" -> remoteItem.setIsAlias(true)
                "cache" -> remoteItem.setIsCache(true)
                "chunker", "compress", "hasher" -> Unit
                "union", "combine" -> {
                    if (maxDepth <= 0) return null
                    val upstreams = remoteJSON.optString("upstreams")
                    if (upstreams.isNotBlank()) {
                        val parts = Regex("\"[^\"]+\"|'[^']+'|\\S+").findAll(upstreams)
                            .map { it.value.trim('"', '\'') }
                            .filter { it.isNotBlank() }
                            .toList()
                        for (raw in parts) {
                            val entry = if (type == "combine" && raw.contains('=')) raw.substringAfter('=') else raw
                            if (entry.startsWith("/") || entry.startsWith(":local:")) {
                                remoteItem.setType("local")
                                remoteItem.setIsPathAlias(true)
                                return remoteItem
                            }
                            if (entry.contains(':')) {
                                val upstreamName = entry.substringBefore(':')
                                if (upstreamName.isNotEmpty()) {
                                    val probe = RemoteItem(upstreamName, type)
                                    val resolved = getRemoteType(remotesJSON, probe, upstreamName, maxDepth - 1)
                                    @Suppress("DEPRECATION")
                                    if (resolved == null || resolved.isRemoteType(RemoteItem.LOCAL) || resolved.isPathAlias) {
                                        remoteItem.setType("local")
                                        remoteItem.setIsPathAlias(true)
                                        return remoteItem
                                    }
                                }
                            }
                        }
                    }
                    remoteItem.setType(type)
                    return remoteItem
                }
                else -> recurse = false
            }

            if (recurse) {
                if (maxDepth <= 0) return null
                var target = remoteJSON.optString("remote")
                if (target.isBlank() || (!target.contains(":") && !target.startsWith("/"))) {
                    return null
                }
                return if (target.startsWith("/") || target.startsWith(":local:")) {
                    remoteItem.setType("local")
                    remoteItem.setIsPathAlias(true)
                    remoteItem
                } else if (target.startsWith(":")) {
                    val inlineType = target.substring(1).substringBefore(':').substringBefore(',')
                    if (inlineType.isBlank()) null else {
                        remoteItem.setType(inlineType)
                        remoteItem
                    }
                } else {
                    target = target.substring(0, target.indexOf(':'))
                    getRemoteType(remotesJSON, remoteItem, target, maxDepth - 1)
                }
            }
            val resolvedType = if (type == "webdav" && remoteJSON.optString("url").startsWith(SafConstants.SAF_REMOTE_URL)) {
                SafConstants.SAF_REMOTE_NAME
            } else {
                type
            }
            remoteItem.setType(resolvedType)
            return remoteItem
        } catch (e: JSONException) {
            FLog.e(TAG, "getRemoteType: error decoding remote type", e)
        }
        return null
    }

    fun configCreate(options: List<String>): Process? {
        val args = ArrayList(options)
        args.removeAll { it == "--obscure" }
        return config("create", args, listOf("--obscure"))
    }

    fun configUpdate(options: List<String>): Process? {
        // Do NOT pass --obscure here so already-obscured values from config dump aren't double-obscured.
        return config("update", ArrayList(options))
    }

    fun config(task: String, options: List<String>, flags: List<String> = emptyList()): Process? {
        if (options.isNotEmpty()) {
            val remoteName = options[0]
            if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remoteName)) {
                FLog.w(TAG, "config: rejected unsafe remote name")
                return null
            }
        }
        if (options.any { it.contains('\r') || it.contains('\n') || it.contains('\u0000') } ||
            flags.any { it.contains('\r') || it.contains('\n') || it.contains('\u0000') }
        ) {
            FLog.w(TAG, "config: rejected control characters in option")
            return null
        }
        val base = createCommand("config", task)
        val commandWithOptions = base + flags.toTypedArray() + arrayOf("--") + options.toTypedArray()
        return try {
            getRuntimeProcess(commandWithOptions)
        } catch (e: IOException) {
            FLog.e(TAG, "configCreate: error starting rclone", e)
            null
        }
    }

    fun getConfig(name: String): HashMap<String, String>? {
        val command = createCommand("config", "dump")
        val output = StringBuilder()
        val errOutput = StringBuffer()
        var process: Process? = null
        val configs = try {
            process = getRuntimeProcess(command, getRcloneEnv(includeSafOverrides = false))
            val errDrainer = startStderrDrainer(process, errOutput)
            BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    output.append(line)
                }
            }
            process.waitFor()
            try {
                errDrainer.join(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (process.exitValue() != 0) {
                FLog.e(
                    TAG,
                    "getConfig: exit %d: %s",
                    process.exitValue(),
                    ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(errOutput.toString().trim())
                )
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    Toasty.error(context, context.getString(R.string.error_getting_config), Toast.LENGTH_SHORT, true).show()
                }
            }
            JSONObject(output.toString())
        } catch (e: IOException) {
            process?.destroy()
            FLog.e(TAG, "getConfig: error retrieving config", e)
            JSONObject()
        } catch (e: InterruptedException) {
            process?.destroy()
            Thread.currentThread().interrupt()
            FLog.e(TAG, "getConfig: error retrieving config", e)
            JSONObject()
        } catch (e: JSONException) {
            process?.destroy()
            FLog.e(TAG, "getConfig: error retrieving config", e)
            JSONObject()
        }

        val selectedConfig = configs.optJSONObject(name) ?: return null
        val options = HashMap<String, String>()
        val keys = selectedConfig.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            options[key] = selectedConfig.optString(key)
        }
        options[RCLONE_CONFIG_NAME_KEY] = name
        return options
    }

    @Throws(IOException::class)
    fun configInteractive(): Process = getRuntimeProcess(createCommand("config"), getRcloneEnv())

    fun deleteRemote(remoteName: String) {
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remoteName)) {
            FLog.w(TAG, "deleteRemote: rejected unsafe remote name")
            return
        }
        val command = createCommandWithOptions("config", "delete", "--", remoteName)
        val errOutput = StringBuffer()
        var process: Process? = null
        try {
            process = getRuntimeProcess(command, getRcloneEnv())
            val errDrainer = startStderrDrainer(process, errOutput)
            BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { reader ->
                while (reader.readLine() != null) {
                }
            }
            process.waitFor()
            try {
                errDrainer.join(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            invalidateConfigCache()
            VaultManager.syncRcloneConfToVault(context)
        } catch (e: IOException) {
            process?.destroy()
            FLog.e(TAG, "deleteRemote: error starting rclone", e)
        } catch (e: InterruptedException) {
            process?.destroy()
            Thread.currentThread().interrupt()
            FLog.e(TAG, "deleteRemote: error starting rclone", e)
        }
    }

    fun obscure(pass: String): String? {
        // Pass plaintext via stdin ("rclone obscure -") so it never appears in /proc/<pid>/cmdline.
        val command = createCommand("obscure", "-")
        val errOutput = StringBuffer()
        var process: Process? = null
        return try {
            process = getRuntimeProcess(command, getRcloneEnv())
            val errDrainer = startStderrDrainer(process, errOutput)
            OutputStreamWriter(process.outputStream, StandardCharsets.UTF_8).use { writer ->
                writer.write(pass)
                writer.write('\n'.code)
                writer.flush()
            }
            val result: String?
            BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { reader ->
                result = reader.readLine()
                while (reader.readLine() != null) {
                }
            }
            process.waitFor()
            try {
                errDrainer.join(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (process.exitValue() != 0) null else result
        } catch (e: IOException) {
            process?.destroy()
            FLog.e(TAG, "obscure: error starting rclone", e)
            null
        } catch (e: InterruptedException) {
            process?.destroy()
            Thread.currentThread().interrupt()
            FLog.e(TAG, "obscure: error starting rclone", e)
            null
        }
    }

    private fun ensureSafServerStarted(remote: RemoteItem) {
        @Suppress("DEPRECATION")
        if (remote.isRemoteType(RemoteItem.SAFW)) {
            try {
                safDAVServer = SafAccessProvider.getServer(context)
            } catch (e: IOException) {
                FLog.e(TAG, "ensureSafServerStarted: failed to start SAF server", e)
            }
        }
    }

    @JvmOverloads
    fun serve(
        protocol: Int,
        port: Int,
        allowRemoteAccess: Boolean,
        user: String?,
        password: String?,
        remote: RemoteItem,
        servePath: String?,
        baseUrl: String? = null,
        optimizeForStreaming: Boolean = false
    ): Process? {
        ensureSafServerStarted(remote)
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remote.name)) return null
        val remoteName = remote.name
        val safeServePath = servePath.orEmpty()
        if (safeServePath.isNotEmpty() && safeServePath != "//$remoteName" &&
            !ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRelativePath(safeServePath)
        ) {
            return null
        }
        val localRemotePath = if (isRawLocal(remote)) "${getLocalRemotePathPrefix(remote, context)}/" else ""
        val path = if (safeServePath.isEmpty() || safeServePath == "//$remoteName") {
            "$remoteName:$localRemotePath"
        } else {
            "$remoteName:$localRemotePath$safeServePath"
        }
        val commandProtocol = when (protocol) {
            SERVE_PROTOCOL_HTTP -> "http"
            SERVE_PROTOCOL_FTP -> "ftp"
            SERVE_PROTOCOL_DLNA -> "dlna"
            else -> "webdav"
        }
        val address = if (allowRemoteAccess) ":$port" else "127.0.0.1:$port"
        val params = createCommandWithOptions("serve", commandProtocol, "--addr", address).toMutableList()

        @Suppress("DEPRECATION")
        val isLocal = remote.isRemoteType(RemoteItem.LOCAL, RemoteItem.SAFW) || remote.isPathAlias
        if (optimizeForStreaming && protocol == SERVE_PROTOCOL_HTTP) {
            params.add("--read-only")
            if (!isLocal) {
                // Stream directly through memory (cache-mode off) to avoid slow flash writes and
                // sparse-file overhead on Android while keeping chunked range requests fast.
                params.addAll(
                    listOf(
                        "--vfs-cache-mode", "off",
                        "--vfs-read-chunk-size", "4M",
                        "--vfs-read-chunk-size-limit", "64M",
                        "--buffer-size", "16M",
                        "--contimeout", "15s",
                        "--timeout", "1m",
                        "--retries", "5",
                        "--low-level-retries", "10"
                    )
                )
            }
        }
        val supportsAuth = protocol != SERVE_PROTOCOL_DLNA
        val supportsBaseUrl = protocol == SERVE_PROTOCOL_HTTP || protocol == SERVE_PROTOCOL_WEBDAV
        if (supportsBaseUrl && !baseUrl.isNullOrEmpty()) {
            params.add("--baseurl")
            params.add(baseUrl)
        }
        val extraEnv = ArrayList<String>()
        if (supportsAuth && !user.isNullOrEmpty()) {
            extraEnv.add("RCLONE_USER=$user")
        }
        if (supportsAuth && !password.isNullOrEmpty()) {
            extraEnv.add("RCLONE_PASS=$password")
        }

        val isLoggingEnabled = PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(context.getString(R.string.pref_key_logs), false)
        if (isLoggingEnabled) {
            val logsDir = File(context.filesDir, "logs").apply { mkdirs() }
            val serveLog = File(logsDir, "serve.log")
            if (serveLog.exists() && serveLog.length() > 5L * 1024L * 1024L) {
                serveLog.delete()
            }
            params.add("--log-file")
            params.add(serveLog.absolutePath)
        }
        params.add("--")
        params.add(path)

        return try {
            val env = getRcloneEnv(*extraEnv.toTypedArray())
            getRuntimeProcess(params.toTypedArray(), env)
        } catch (e: IOException) {
            FLog.e(TAG, "serve: error starting rclone", e)
            null
        }
    }

    @Deprecated("Use overload with useMD5Sum")
    fun sync(remoteItem: RemoteItem, localPath: String, remotePath: String, syncDirection: Int): Process? =
        sync(remoteItem, localPath, remotePath, syncDirection, false)

    fun sync(
        remoteItem: RemoteItem,
        localPath: String,
        remotePath: String,
        syncDirection: Int,
        useMD5Sum: Boolean
    ): Process? {
        ensureSafServerStarted(remoteItem)
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remoteItem.name)) {
            FLog.w(TAG, "sync: rejected unsafe remote name")
            return null
        }
        if (remotePath != "//${remoteItem.name}" && !ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRelativePath(remotePath)) {
            FLog.w(TAG, "sync: rejected unsafe remote path")
            return null
        }
        if (isPrivateAppPath(localPath)) {
            FLog.w(TAG, "sync: blocked access to app-private directory")
            return null
        }
        val remoteName = remoteItem.name
        val localRemotePath = if (isRawLocal(remoteItem)) "${getLocalRemotePathPrefix(remoteItem, context)}/" else ""
        val remoteSection = if (remotePath == "//$remoteName") {
            "$remoteName:$localRemotePath"
        } else {
            "$remoteName:$localRemotePath$remotePath"
        }

        val defaultParameter = mutableListOf("--transfers", "1", "--stats=1s", "--stats-log-level", "NOTICE", "--use-json-log")
        if (useMD5Sum) defaultParameter.add("--checksum")

        val directionParameter = when (syncDirection) {
            SyncDirectionObject.SYNC_LOCAL_TO_REMOTE -> mutableListOf<String>("sync").apply { addAll(defaultParameter); add("--"); add(localPath); add(remoteSection) }
            SyncDirectionObject.SYNC_REMOTE_TO_LOCAL -> mutableListOf<String>("sync").apply { addAll(defaultParameter); add("--"); add(remoteSection); add(localPath) }
            SyncDirectionObject.COPY_LOCAL_TO_REMOTE -> mutableListOf<String>("copy").apply { addAll(defaultParameter); add("--"); add(localPath); add(remoteSection) }
            SyncDirectionObject.COPY_REMOTE_TO_LOCAL -> mutableListOf<String>("copy").apply { addAll(defaultParameter); add("--"); add(remoteSection); add(localPath) }
            else -> return null
        }

        return try {
            getRuntimeProcess(createCommandWithOptions(directionParameter), getRcloneEnv())
        } catch (e: IOException) {
            FLog.e(TAG, "sync: error starting rclone", e)
            null
        }
    }

    fun downloadFile(remote: RemoteItem, downloadItem: FileItem, downloadPath: String): Process? {
        ensureSafServerStarted(remote)
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remote.name)) return null
        if (isPrivateAppPath(downloadPath)) {
            FLog.w(TAG, "downloadFile: blocked download into app-private directory")
            return null
        }
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRelativePath(downloadItem.path)) {
            FLog.w(TAG, "downloadFile: blocked unsafe remote path")
            return null
        }
        if (downloadItem.isDir) {
            if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeSingleName(downloadItem.name)) {
                FLog.w(TAG, "downloadFile: blocked unsafe directory name")
                return null
            }
            val baseDir = File(downloadPath)
            val targetDir = File(baseDir, downloadItem.name)
            if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isPathInside(targetDir, baseDir)) {
                FLog.w(TAG, "downloadFile: blocked directory path traversal")
                return null
            }
        }
        var remoteFilePath = "${remote.name}:"
        if (isRawLocal(remote)) {
            remoteFilePath += "${getLocalRemotePathPrefix(remote, context)}/"
        }
        remoteFilePath += downloadItem.path

        val localFilePath = encodePath(
            if (downloadItem.isDir) "$downloadPath/${downloadItem.name}" else downloadPath
        )
        val command = createCommandWithOptions(
            "copy", "--transfers", "1", "--stats=1s", "--stats-log-level", "NOTICE", "--use-json-log",
            "--", remoteFilePath, localFilePath
        )
        return try {
            getRuntimeProcess(command, getRcloneEnv())
        } catch (e: IOException) {
            FLog.e(TAG, "downloadFile: error starting rclone", e)
            null
        }
    }

    /**
     * Downloads a single remote file directly to the caller-specified sanitized [destinationFile]
     * using `rclone copyto` so an untrusted remote filename can never escape the target directory.
     */
    fun downloadToFile(remote: RemoteItem, downloadItem: FileItem, destinationFile: File): Process? {
        ensureSafServerStarted(remote)
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remote.name)) {
            return null
        }
        if (downloadItem.isDir || !ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRelativePath(downloadItem.path)) {
            return null
        }
        var remoteFilePath = "${remote.name}:"
        if (isRawLocal(remote)) {
            remoteFilePath += "${getLocalRemotePathPrefix(remote, context)}/"
        }
        remoteFilePath += downloadItem.path
        val command = createCommandWithOptions(
            "copyto", "--transfers", "1", "--stats=1s", "--stats-log-level", "NOTICE", "--use-json-log",
            "--", remoteFilePath, encodePath(destinationFile.absolutePath)
        )
        return try {
            getRuntimeProcess(command, getRcloneEnv())
        } catch (e: IOException) {
            FLog.e(TAG, "downloadToFile: error starting rclone", e)
            null
        }
    }

    fun uploadFile(remote: RemoteItem, uploadPath: String, uploadFile: String): Process? {
        ensureSafServerStarted(remote)
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remote.name)) return null
        if (isPrivateAppPath(uploadFile)) {
            FLog.w(TAG, "uploadFile: blocked upload from app-private directory")
            return null
        }
        if (uploadPath != "//${remote.name}" && !ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRelativePath(uploadPath)) {
            return null
        }
        val remoteName = remote.name
        val localRemotePath = if (isRawLocal(remote)) "${getLocalRemotePathPrefix(remote, context)}/" else ""
        val trimmedUploadFile = uploadFile.trimEnd('/')
        val file = File(trimmedUploadFile)
        val path = if (file.isDirectory) {
            val dirName = trimmedUploadFile.substring(trimmedUploadFile.lastIndexOf('/') + 1)
            if (uploadPath == "//$remoteName") {
                "$remoteName:$localRemotePath$dirName"
            } else {
                "$remoteName:$localRemotePath$uploadPath/$dirName"
            }
        } else {
            if (uploadPath == "//$remoteName") {
                "$remoteName:$localRemotePath"
            } else {
                "$remoteName:$localRemotePath$uploadPath"
            }
        }

        val command = createCommandWithOptions(
            "copy", "--transfers", "1", "--stats=1s", "--stats-log-level", "NOTICE", "--use-json-log",
            "--", trimmedUploadFile, path
        )
        return try {
            getRuntimeProcess(command, getRcloneEnv())
        } catch (e: IOException) {
            FLog.e(TAG, "uploadFile: error starting rclone", e)
            null
        }
    }

    private fun encodePath(localFilePath: String): String =
        if (localFilePath.indexOf('\u0000') < 0) localFilePath else localFilePath.replace('\u0000', '\u2400')

    fun deleteItems(remote: RemoteItem, deleteItem: FileItem): Process? {
        ensureSafServerStarted(remote)
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remote.name) ||
            !ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRelativePath(deleteItem.path)
        ) {
            return null
        }
        val localRemotePath = if (isRawLocal(remote)) "${getLocalRemotePathPrefix(remote, context)}/" else ""
        val filePath = "${remote.name}:$localRemotePath${deleteItem.path}"
        val command = if (deleteItem.isDir) {
            createCommandWithOptions("purge", "--stats=1s", "--stats-log-level", "NOTICE", "--use-json-log", "--", filePath)
        } else {
            createCommandWithOptions("deletefile", "--stats=1s", "--stats-log-level", "NOTICE", "--use-json-log", "--", filePath)
        }
        return try {
            getRuntimeProcess(command, getRcloneEnv())
        } catch (e: IOException) {
            FLog.e(TAG, "deleteItems: error starting rclone", e)
            null
        }
    }

    fun makeDirectory(remote: RemoteItem, path: String): Boolean {
        ensureSafServerStarted(remote)
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remote.name) ||
            !ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRelativePath(path)
        ) {
            return false
        }
        val localRemotePath = if (isRawLocal(remote)) "${getLocalRemotePathPrefix(remote, context)}/" else ""
        val command = createCommandWithOptions("mkdir", "--", "${remote.name}:$localRemotePath$path")
        val errOutput = StringBuffer()
        var process: Process? = null
        return try {
            process = getRuntimeProcess(command, getRcloneEnv())
            val errDrainer = startStderrDrainer(process, errOutput)
            BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { reader ->
                while (reader.readLine() != null) {
                }
            }
            process.waitFor()
            try {
                errDrainer.join(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (process.exitValue() != 0) {
                val errText = ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(errOutput.toString().trim())
                FLog.e(TAG, "makeDirectory: exit %d: %s", process.exitValue(), errText)
                val prefs = PreferenceManager.getDefaultSharedPreferences(context)
                if (errText.isNotEmpty() && prefs.getBoolean(context.getString(R.string.pref_key_logs), false) && !VaultManager.isLocked(context)) {
                    log2File.log(errText)
                }
                false
            } else {
                true
            }
        } catch (e: IOException) {
            process?.destroy()
            FLog.e(TAG, "makeDirectory: error running rclone", e)
            false
        } catch (e: InterruptedException) {
            process?.destroy()
            Thread.currentThread().interrupt()
            FLog.e(TAG, "makeDirectory: error running rclone", e)
            false
        }
    }

    fun moveTo(remote: RemoteItem, moveItem: FileItem, newLocation: String): Process? {
        ensureSafServerStarted(remote)
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remote.name) ||
            !ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeSingleName(moveItem.name) ||
            !ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRelativePath(moveItem.path)
        ) {
            FLog.w(TAG, "moveTo: blocked unsafe move path/name")
            return null
        }
        val remoteName = remote.name
        val localRemotePath = if (isRawLocal(remote)) "${getLocalRemotePathPrefix(remote, context)}/" else ""
        val oldFilePath = "$remoteName:$localRemotePath${moveItem.path}"
        val newFilePath = if (newLocation == "//$remoteName") {
            "$remoteName:$localRemotePath${moveItem.name}"
        } else {
            if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRelativePath(newLocation)) {
                return null
            }
            "$remoteName:$localRemotePath$newLocation/${moveItem.name}"
        }
        return try {
            getRuntimeProcess(
                createCommandWithOptions("moveto", "--stats=1s", "--stats-log-level", "NOTICE", "--use-json-log", "--", oldFilePath, newFilePath),
                getRcloneEnv()
            )
        } catch (e: IOException) {
            FLog.e(TAG, "moveTo: error starting rclone", e)
            null
        }
    }

    fun moveTo(remote: RemoteItem, oldFile: String, newFile: String): Boolean {
        ensureSafServerStarted(remote)
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remote.name) ||
            !ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRelativePath(oldFile) ||
            !ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRelativePath(newFile)
        ) {
            return false
        }
        val remoteName = remote.name
        val localRemotePath = if (isRawLocal(remote)) "${getLocalRemotePathPrefix(remote, context)}/" else ""
        val oldFilePath = "$remoteName:$localRemotePath$oldFile"
        val newFilePath = "$remoteName:$localRemotePath$newFile"
        val errOutput = StringBuffer()
        var process: Process? = null
        return try {
            process = getRuntimeProcess(createCommandWithOptions("moveto", "--", oldFilePath, newFilePath), getRcloneEnv())
            val errDrainer = startStderrDrainer(process, errOutput)
            BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { reader ->
                while (reader.readLine() != null) {
                }
            }
            process.waitFor()
            try {
                errDrainer.join(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (process.exitValue() != 0) {
                val errText = ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(errOutput.toString().trim())
                FLog.e(TAG, "moveTo: exit %d: %s", process.exitValue(), errText)
                val prefs = PreferenceManager.getDefaultSharedPreferences(context)
                if (errText.isNotEmpty() && prefs.getBoolean(context.getString(R.string.pref_key_logs), false) && !VaultManager.isLocked(context)) {
                    log2File.log(errText)
                }
                false
            } else {
                true
            }
        } catch (e: IOException) {
            process?.destroy()
            FLog.e(TAG, "moveTo: error running rclone", e)
            false
        } catch (e: InterruptedException) {
            process?.destroy()
            Thread.currentThread().interrupt()
            FLog.e(TAG, "moveTo: error running rclone", e)
            false
        }
    }

    class DownloadPipeHandle(
        val inputStream: InputStream,
        val process: Process,
        private val errOutput: StringBuffer,
        private val errDrainer: Thread
    ) {
        fun destroy() {
            try {
                inputStream.close()
            } catch (_: IOException) {
            }
            process.destroy()
        }

        fun awaitExit(): Int {
            return try {
                val exit = process.waitFor()
                try {
                    errDrainer.join(500)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
                exit
            } catch (_: InterruptedException) {
                process.destroy()
                Thread.currentThread().interrupt()
                -1
            }
        }

        fun errorText(): String = errOutput.toString().trim()
    }

    class UploadPipeHandle(
        val outputStream: OutputStream,
        val process: Process,
        private val errOutput: StringBuffer,
        private val errDrainer: Thread,
        private val stdoutDrainer: Thread? = null
    ) {
        fun destroy() {
            // Destroy the rclone rcat process BEFORE closing stdin so cancel does not send a clean EOF.
            process.destroy()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try {
                    if (!process.waitFor(300, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                        process.destroyForcibly()
                    }
                } catch (_: InterruptedException) {
                    process.destroyForcibly()
                    Thread.currentThread().interrupt()
                }
            }
            try {
                outputStream.close()
            } catch (_: IOException) {
            }
        }

        fun awaitExit(): Int {
            return try {
                val exit = process.waitFor()
                var interrupted = false
                try {
                    stdoutDrainer?.join(500)
                } catch (_: InterruptedException) {
                    interrupted = true
                }
                try {
                    errDrainer.join(500)
                } catch (_: InterruptedException) {
                    interrupted = true
                }
                if (interrupted) {
                    Thread.currentThread().interrupt()
                }
                exit
            } catch (_: InterruptedException) {
                process.destroy()
                Thread.currentThread().interrupt()
                -1
            }
        }

        fun errorText(): String = errOutput.toString().trim()
    }

    @Throws(IOException::class)
    fun downloadToPipeHandle(rclonePath: String): DownloadPipeHandle {
        val process = getRuntimeProcess(createCommandWithOptions("cat", "--", rclonePath), getRcloneEnv())
        try {
            process.outputStream.close()
        } catch (_: IOException) {
        }
        val errOutput = StringBuffer()
        val errDrainer = startStderrDrainer(process, errOutput)
        return DownloadPipeHandle(process.inputStream, process, errOutput, errDrainer)
    }

    @Throws(IOException::class)
    fun uploadFromPipeHandle(rclonePath: String): UploadPipeHandle {
        val process = getRuntimeProcess(
            createCommandWithOptions("rcat", "--streaming-upload-cutoff", "500K", "--", rclonePath),
            getRcloneEnv()
        )
        val stdoutDrainer = Thread({
            try {
                process.inputStream.use { s ->
                    val buf = ByteArray(16 * 1024)
                    while (s.read(buf) != -1) {
                    }
                }
            } catch (_: IOException) {
            }
        }, "rclone-rcat-out").apply {
            isDaemon = true
            start()
        }
        val errOutput = StringBuffer()
        val errDrainer = startStderrDrainer(process, errOutput)
        return UploadPipeHandle(process.outputStream, process, errOutput, errDrainer, stdoutDrainer)
    }

    @Throws(IOException::class)
    fun downloadToPipe(rclonePath: String): InputStream = downloadToPipeHandle(rclonePath).inputStream

    @Throws(IOException::class)
    fun uploadFromPipe(rclonePath: String): OutputStream = uploadFromPipeHandle(rclonePath).outputStream

    fun emptyTrashCan(remote: String): Boolean {
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remote)) return false
        val command = createCommandWithOptions("cleanup", "--", "$remote:")
        val errOutput = StringBuffer()
        var process: Process? = null
        return try {
            process = getRuntimeProcess(command, getRcloneEnv())
            val errDrainer = startStderrDrainer(process, errOutput)
            BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { reader ->
                while (reader.readLine() != null) {
                }
            }
            process.waitFor()
            try {
                errDrainer.join(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            process.exitValue() == 0
        } catch (e: IOException) {
            process?.destroy()
            FLog.e(TAG, "emptyTrashCan: error running rclone", e)
            false
        } catch (e: InterruptedException) {
            process?.destroy()
            Thread.currentThread().interrupt()
            FLog.e(TAG, "emptyTrashCan: error running rclone", e)
            false
        }
    }

    fun link(remote: RemoteItem, filePath: String): String? {
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remote.name)) return null
        if (filePath != "//${remote.name}" && !ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRelativePath(filePath)) return null
        var linkPath = "${remote.name}:"
        if (isRawLocal(remote)) linkPath += "${getLocalRemotePathPrefix(remote, context)}/"
        if (filePath != "//${remote.name}") linkPath += filePath

        val command = createCommandWithOptions("link", "--", linkPath)
        val errOutput = StringBuffer()
        var process: Process? = null
        return try {
            process = getRuntimeProcess(command, getRcloneEnv())
            val errDrainer = startStderrDrainer(process, errOutput)
            val firstLine: String?
            BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { reader ->
                firstLine = reader.readLine()
                while (reader.readLine() != null) {
                }
            }
            process.waitFor()
            try {
                errDrainer.join(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (process.exitValue() != 0) {
                FLog.e(
                    TAG,
                    "link: exit %d: %s",
                    process.exitValue(),
                    ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(errOutput.toString().trim())
                )
                null
            } else {
                firstLine
            }
        } catch (e: IOException) {
            process?.destroy()
            FLog.e(TAG, "link: error running rclone", e)
            null
        } catch (e: InterruptedException) {
            process?.destroy()
            Thread.currentThread().interrupt()
            FLog.e(TAG, "link: error running rclone", e)
            null
        }
    }

    private fun calculateHash(remote: RemoteItem, fileItem: FileItem, hashCommand: String): String {
        ensureSafServerStarted(remote)
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remote.name) ||
            !ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRelativePath(fileItem.path)
        ) {
            return context.getString(R.string.hash_error)
        }
        val localRemotePath = if (isRawLocal(remote)) "${getLocalRemotePathPrefix(remote, context)}/" else ""
        val remoteAndPath = "${remote.name}:$localRemotePath${fileItem.path}"
        val command = createCommandWithOptions(hashCommand, "--", remoteAndPath)
        val errOutput = StringBuffer()
        var process: Process? = null
        return try {
            process = getRuntimeProcess(command, getRcloneEnv())
            val errDrainer = startStderrDrainer(process, errOutput)
            val line: String?
            BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { reader ->
                line = reader.readLine()
                while (reader.readLine() != null) {
                }
            }
            process.waitFor()
            try {
                errDrainer.join(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (process.exitValue() != 0) {
                FLog.e(
                    TAG,
                    "%s: exit %d: %s",
                    hashCommand,
                    process.exitValue(),
                    ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(errOutput.toString().trim())
                )
                return context.getString(R.string.hash_error)
            }
            if (line.isNullOrBlank()) {
                return context.getString(R.string.hash_unsupported)
            }
            val split = line.trim().split(Regex("\\s+"))
            if (split.isEmpty() || split[0].isBlank()) {
                context.getString(R.string.hash_unsupported)
            } else {
                split[0]
            }
        } catch (e: IOException) {
            process?.destroy()
            FLog.e(TAG, "%s: error running rclone", e, hashCommand)
            context.getString(R.string.hash_error)
        } catch (e: InterruptedException) {
            process?.destroy()
            Thread.currentThread().interrupt()
            FLog.e(TAG, "%s: error running rclone", e, hashCommand)
            context.getString(R.string.hash_error)
        }
    }

    fun calculateMD5(remote: RemoteItem, fileItem: FileItem): String =
        calculateHash(remote, fileItem, "md5sum")

    fun calculateSHA1(remote: RemoteItem, fileItem: FileItem): String =
        calculateHash(remote, fileItem, "sha1sum")

    fun getRcloneVersion(): String {
        val command = createCommand("--version")
        val result = ArrayList<String>()
        val errOutput = StringBuffer()
        var process: Process? = null
        try {
            process = getRuntimeProcess(command, getRcloneEnv())
            val errDrainer = startStderrDrainer(process, errOutput)
            BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    result.add(line!!)
                }
            }
            process.waitFor()
            try {
                errDrainer.join(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (process.exitValue() != 0) {
                FLog.e(TAG, "getRcloneVersion: exit %d: %s", process.exitValue(), errOutput.toString().trim())
                return "-1"
            }
        } catch (e: IOException) {
            process?.destroy()
            FLog.e(TAG, "getRcloneVersion: error running rclone", e)
            return "-1"
        } catch (e: InterruptedException) {
            process?.destroy()
            Thread.currentThread().interrupt()
            FLog.e(TAG, "getRcloneVersion: error running rclone", e)
            return "-1"
        }
        if (result.isEmpty()) return "-1"
        val version = result[0].split(Regex("\\s+"))
        return if (version.size > 1) version[1] else "-1"
    }

    fun reconnectRemote(remoteItem: RemoteItem): Process? {
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remoteItem.name)) return null
        val command = createCommand("config", "reconnect", "--", "${remoteItem.name}:")
        return try {
            getRuntimeProcess(command, getRcloneEnv())
        } catch (e: IOException) {
            null
        }
    }

    /**
     * Re-authenticates [remoteItem] using `rclone config update` with pre-answered ephemeral
     * `config_*` choices so non-TTY Android pipes never hang waiting for interactive `y/n>` prompts.
     */
    fun reconnectRemoteOauth(
        remoteItem: RemoteItem,
        useBrowser: Boolean,
        manualToken: String? = null
    ): Process? {
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remoteItem.name)) return null
        val cleanToken = manualToken?.replace("\r", "")?.replace("\n", "")?.replace("\u0000", "")?.trim()
        val command = if (useBrowser) {
            createCommand(
                "config", "update", "--", remoteItem.name,
                "config_refresh_token=true",
                "config_is_local=true"
            )
        } else if (!cleanToken.isNullOrBlank()) {
            createCommand("config", "update", "--", remoteItem.name, "token=$cleanToken")
        } else {
            createCommand("config", "reconnect", "--", "${remoteItem.name}:")
        }
        return try {
            getRuntimeProcess(command, getRcloneEnv())
        } catch (e: IOException) {
            FLog.e(TAG, "reconnectRemoteOauth: error starting rclone", e)
            null
        }
    }

    fun aboutRemote(remoteItem: RemoteItem): AboutResult {
        ensureSafServerStarted(remoteItem)
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRemoteNameForExec(remoteItem.name)) return AboutResult()
        val command = createCommand("about", "--json", "--", "${remoteItem.name}:")
        val output = StringBuilder()
        val errOutput = StringBuffer()
        var process: Process? = null
        val aboutJSON = try {
            process = getRuntimeProcess(command, getRcloneEnv())
            val errDrainer = startStderrDrainer(process, errOutput)
            BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    output.append(line)
                }
            }
            process.waitFor()
            try {
                errDrainer.join(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (process.exitValue() != 0) {
                val errText = ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(errOutput.toString().trim())
                FLog.e(TAG, "aboutRemote: rclone error, exit(%d): %s", process.exitValue(), errText)
                val prefs = PreferenceManager.getDefaultSharedPreferences(context)
                if (errText.isNotEmpty() && prefs.getBoolean(context.getString(R.string.pref_key_logs), false) && !VaultManager.isLocked(context)) {
                    log2File.log(errText)
                }
                return AboutResult()
            }
            JSONObject(output.toString())
        } catch (e: IOException) {
            process?.destroy()
            FLog.e(TAG, "aboutRemote: unexpected error", e)
            return AboutResult()
        } catch (e: InterruptedException) {
            process?.destroy()
            Thread.currentThread().interrupt()
            FLog.e(TAG, "aboutRemote: unexpected error", e)
            return AboutResult()
        } catch (e: JSONException) {
            process?.destroy()
            FLog.e(TAG, "aboutRemote: unexpected error", e)
            return AboutResult()
        }

        return try {
            AboutResult(
                if (!aboutJSON.isNull("used")) aboutJSON.getLong("used") else -1L,
                if (!aboutJSON.isNull("total")) aboutJSON.getLong("total") else -1L,
                if (!aboutJSON.isNull("free")) aboutJSON.getLong("free") else -1L,
                if (!aboutJSON.isNull("trashed")) aboutJSON.getLong("trashed") else -1L
            )
        } catch (e: JSONException) {
            FLog.e(TAG, "aboutRemote: JSON format error ", e)
            AboutResult()
        }
    }

    class AboutResult(
        val used: Long,
        val total: Long,
        val free: Long,
        val trashed: Long
    ) {
        private var failed: Boolean = false

        constructor() : this(-1L, -1L, -1L, -1L) {
            failed = true
        }

        fun hasFailed(): Boolean = failed
    }

    fun isConfigEncrypted(): Boolean {
        val confFile = File(rcloneConf)
        val confStamp = currentConfigStamp(confFile) ?: return false
        val startGen: Long
        synchronized(configCacheLock) {
            startGen = configCacheGeneration
            if (cachedEncryptedStamp == confStamp && cachedIsEncrypted != null) {
                return cachedIsEncrypted!!
            }
        }
        val command = createCommand("--ask-password=false", "listremotes")
        val errOutput = StringBuffer()
        var proc: Process? = null
        var errDrainer: Thread? = null
        var cacheable = true
        val encrypted = try {
            proc = getRuntimeProcess(command, getRcloneEnv())
            try {
                proc.outputStream.close()
            } catch (_: IOException) {
            }
            errDrainer = startStderrDrainer(proc, errOutput)
            BufferedReader(InputStreamReader(proc.inputStream, StandardCharsets.UTF_8), 4096).use { reader ->
                while (reader.readLine() != null) {
                }
            }
            proc.waitFor()
            try {
                errDrainer.join(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (proc.exitValue() == 0) {
                false
            } else {
                val err = errOutput.toString().lowercase(Locale.ROOT)
                if (err.contains("password") || err.contains("decrypt") || err.contains("encrypted")) {
                    true
                } else {
                    cacheable = false
                    FLog.w(TAG, "isConfigEncrypted: non-zero exit (%d) without encryption marker: %s", proc.exitValue(), errOutput.toString().trim())
                    false
                }
            }
        } catch (e: IOException) {
            proc?.destroy()
            FLog.e(TAG, "Error running rclone %s", e, Arrays.toString(command))
            return false
        } catch (e: InterruptedException) {
            proc?.destroy()
            Thread.currentThread().interrupt()
            FLog.e(TAG, "Error running rclone %s", e, Arrays.toString(command))
            return false
        } finally {
            if (errDrainer != null && errDrainer.isAlive) {
                try {
                    errDrainer.join(500)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }
        if (cacheable) {
            synchronized(configCacheLock) {
                if (configCacheGeneration == startGen && currentConfigStamp(confFile) == confStamp) {
                    cachedEncryptedStamp = confStamp
                    cachedIsEncrypted = encrypted
                }
            }
        }
        return encrypted
    }

    fun decryptConfig(password: String): Boolean {
        val appsFileDir = context.filesDir
        val file = File(appsFileDir, "rclone.conf")
        val tempFile = File.createTempFile("rclone.conf-", ".tmp", appsFileDir)
        val command = createCommand("--ask-password=false", "config", "show")
        val env = getRcloneEnv("RCLONE_CONFIG_PASS=$password")
        val errOutput = StringBuffer()
        val process = try {
            getRuntimeProcess(command, env)
        } catch (e: IOException) {
            VaultCrypto.secureDelete(tempFile)
            FLog.e(TAG, "decryptConfig: error running rclone", e)
            return false
        }

        val errDrainer = startStderrDrainer(process, errOutput)
        try {
            // Stream decrypted stdout directly to temp file rather than buffering the whole config in heap Strings.
            FileOutputStream(tempFile).use { fos ->
                process.inputStream.copyTo(fos, 16 * 1024)
                fos.flush()
                fos.fd.sync()
            }
            process.waitFor()
            errDrainer.join(500)
            if (process.exitValue() != 0) {
                FLog.w(TAG, "decryptConfig: exit %d", process.exitValue())
                return false
            }
            val replaced = VaultManager.runIfUnlocked(context) {
                replaceFileAtomically(tempFile, file)
                invalidateConfigCache()
                VaultManager.syncRcloneConfToVault(context)
                true
            }
            return replaced
        } catch (e: IOException) {
            process.destroy()
            FLog.e(TAG, "decryptConfig: error decrypting/replacing config", e)
            return false
        } catch (e: InterruptedException) {
            process.destroy()
            Thread.currentThread().interrupt()
            FLog.e(TAG, "decryptConfig: error waiting for rclone", e)
            return false
        } finally {
            if (tempFile.exists()) {
                VaultCrypto.secureDelete(tempFile)
            }
        }
    }

    fun isConfigFileCreated(): Boolean = File("${context.filesDir.path}/rclone.conf").exists()

    fun searchExternalConfig(): Uri? {
        for (dir in context.getExternalFilesDirs(null)) {
            if (dir == null) continue
            val file = File(dir, "rclone.conf")
            if (file.exists() && isValidConfig(file.absolutePath)) {
                return Uri.fromFile(file)
            }
        }
        return null
    }

    @Throws(IOException::class)
    fun getFileFromZip(uri: Uri, target: String, targetfile: File): File? {
        val inputStream = try {
            context.contentResolver.openInputStream(uri)
        } catch (e: NullPointerException) {
            throw IOException(e)
        } ?: throw IOException("Could not open zip stream")

        ZipInputStream(BufferedInputStream(inputStream)).use { zipInputStream ->
            var zipEntry: ZipEntry?
            var entryCount = 0
            var foundTarget = false
            val maxBytes = if (target == "rclone.conf") 8L * 1024L * 1024L else 4L * 1024L * 1024L
            val buffer = ByteArray(4096)
            while (zipInputStream.nextEntry.also { zipEntry = it } != null) {
                entryCount++
                if (entryCount > 64) {
                    throw IOException("ZIP archive contains too many entries")
                }
                if (zipEntry!!.name == target) {
                    if (foundTarget) {
                        throw IOException("ZIP archive contains duplicate entry: $target")
                    }
                    foundTarget = true
                    FileOutputStream(targetfile).use { out ->
                        var totalRead = 0L
                        var count: Int
                        while (zipInputStream.read(buffer).also { count = it } != -1) {
                            totalRead += count
                            if (totalRead > maxBytes) {
                                throw IOException("ZIP entry exceeds maximum allowed size: $target")
                            }
                            out.write(buffer, 0, count)
                        }
                        out.flush()
                        out.fd.sync()
                    }
                }
                zipInputStream.closeEntry()
            }
            if (foundTarget) return targetfile
        }
        return null
    }

    @Throws(Exception::class)
    fun readDatabaseJson(uri: Uri): String = readTextfileFromZip(uri, "rcx.json-tmp", "rcx.json")

    @Throws(Exception::class)
    fun readSharedPrefs(uri: Uri): String = readTextfileFromZip(uri, "rcx.prefs-tmp", "rcx.prefs")

    @Throws(Exception::class)
    fun readTextfileFromZip(uri: Uri, tempfile: String, targetfile: String): String {
        val temp = File.createTempFile(tempfile, ".tmp", context.filesDir)
        return try {
            val extracted = getFileFromZip(uri, targetfile, temp)
                ?: throw FileNotFoundException("Missing zip entry: $targetfile")
            val json = StringBuilder()
            InputStreamReader(FileInputStream(extracted), StandardCharsets.UTF_8).use { reader ->
                val buffer = CharArray(4096)
                var numRead: Int
                while (reader.read(buffer, 0, buffer.size).also { numRead = it } > 0) {
                    if (json.length + numRead > MAX_ZIP_TEXT_CHARS) {
                        throw IOException("ZIP text entry exceeds maximum allowed size: $targetfile")
                    }
                    json.append(buffer, 0, numRead)
                }
            }
            json.toString()
        } finally {
            VaultCrypto.secureDelete(temp)
        }
    }

    @Throws(IOException::class)
    private fun replaceFileAtomically(tempFile: File, targetFile: File) {
        if (tempFile.renameTo(targetFile)) return
        val backupFile = File(targetFile.parentFile, "${targetFile.name}.bak")
        var backedUp = false
        try {
            if (targetFile.exists()) {
                backupFile.delete()
                backedUp = targetFile.renameTo(backupFile)
            }
            if (!tempFile.renameTo(targetFile)) {
                FileInputStream(tempFile).use { input ->
                    FileOutputStream(targetFile).use { out ->
                        input.copyTo(out, 4096)
                        out.flush()
                        out.fd.sync()
                    }
                }
                VaultCrypto.secureDelete(tempFile)
            }
            if (backedUp) {
                VaultCrypto.secureDelete(backupFile)
            }
        } catch (e: Exception) {
            if (backedUp && backupFile.exists() && !targetFile.exists()) {
                backupFile.renameTo(targetFile)
            }
            throw e
        }
    }

    @Throws(Exception::class)
    fun copyConfigFileFromZip(uri: Uri): Boolean {
        val appsFileDir = context.filesDir
        val tempFile = File.createTempFile("rclone.conf-", ".tmp", appsFileDir)
        val configFile = File(appsFileDir, "rclone.conf")
        return try {
            val extracted = getFileFromZip(uri, "rclone.conf", tempFile) ?: return false
            if (isValidConfig(extracted.absolutePath)) {
                VaultManager.runIfUnlocked(context) {
                    replaceFileAtomically(extracted, configFile)
                    invalidateConfigCache()
                    VaultManager.syncRcloneConfToVault(context)
                    true
                }
            } else {
                false
            }
        } finally {
            if (tempFile.exists()) {
                VaultCrypto.secureDelete(tempFile)
            }
        }
    }

    @Throws(IOException::class)
    fun copyConfigFile(uri: Uri): Boolean {
        val appsFileDir = context.filesDir
        val tempFile = File.createTempFile("rclone.conf-", ".tmp", appsFileDir)
        val configFile = File(appsFileDir, "rclone.conf")
        return try {
            try {
                val inputStream = context.contentResolver.openInputStream(uri)
                    ?: throw IOException("Could not open selected config file")
                inputStream.use { input ->
                    FileOutputStream(tempFile).use { out ->
                        val buffer = ByteArray(4096)
                        var total = 0L
                        val maxBytes = 8L * 1024L * 1024L
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            total += read
                            if (total > maxBytes) {
                                throw IOException("Config file exceeds maximum allowed size")
                            }
                            out.write(buffer, 0, read)
                        }
                        out.flush()
                        out.fd.sync()
                    }
                }
            } catch (e: NullPointerException) {
                throw IOException(e)
            }

            if (isValidConfig(tempFile.absolutePath)) {
                VaultManager.runIfUnlocked(context) {
                    replaceFileAtomically(tempFile, configFile)
                    invalidateConfigCache()
                    VaultManager.syncRcloneConfToVault(context)
                    true
                }
            } else {
                false
            }
        } finally {
            if (tempFile.exists()) {
                VaultCrypto.secureDelete(tempFile)
            }
        }
    }

    fun isValidConfig(path: String): Boolean {
        val loggingEnabled = PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(context.getString(R.string.pref_key_logs), false)
        val command = if (loggingEnabled) {
            arrayOf(rclone, "-v", "--ask-password=false", "--config", path, "listremotes")
        } else {
            arrayOf(rclone, "--ask-password=false", "--config", path, "listremotes")
        }
        val errOutput = StringBuffer()
        val stdOutput = StringBuilder()
        var process: Process? = null
        return try {
            process = getRuntimeProcess(command, getRcloneEnv())
            val errDrainer = startStderrDrainer(process, errOutput)
            BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { stdOut ->
                var line: String?
                while (stdOut.readLine().also { line = it } != null) {
                    if (stdOutput.length < 4096) {
                        stdOutput.append(line).append('\n')
                    }
                }
            }
            process.waitFor()
            try {
                errDrainer.join(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (process.exitValue() != 0) {
                val hasEncryptHeader = try {
                    File(path).bufferedReader(StandardCharsets.UTF_8).use { reader ->
                        var matched = false
                        repeat(10) {
                            val line = reader.readLine() ?: return@use matched
                            if (line.trim() == "RCLONE_ENCRYPT_V0:") {
                                matched = true
                                return@use true
                            }
                        }
                        matched
                    }
                } catch (_: IOException) {
                    false
                }
                val combined = "$stdOutput\n$errOutput".lowercase(Locale.ROOT)
                if (hasEncryptHeader ||
                    combined.contains("couldn't decrypt configuration") ||
                    combined.contains("failed to decrypt configuration") ||
                    combined.contains("unable to decrypt configuration") ||
                    combined.contains("enter configuration password") ||
                    combined.contains("password not set")
                ) {
                    return true
                }
                FLog.w(
                    TAG,
                    "isValidConfig: rejected config (exit %d): %s",
                    process.exitValue(),
                    ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(errOutput.toString().trim())
                )
                return false
            }
            true
        } catch (e: IOException) {
            process?.destroy()
            false
        } catch (e: InterruptedException) {
            process?.destroy()
            Thread.currentThread().interrupt()
            false
        }
    }

    @Throws(IOException::class)
    fun exportEncryptedConfigFile(uri: Uri, password: CharArray) {
        val configFile = File(rcloneConf)
        val inputStream = context.contentResolver.openInputStream(Uri.fromFile(configFile))
            ?: throw IOException("Could not open source stream for backup export")
        val baos = java.io.ByteArrayOutputStream()
        try {
            inputStream.use { ins ->
                ZipOutputStream(baos).use { zos ->
                    zos.putNextEntry(ZipEntry("rcx.json"))
                    zos.write(Exporter.create(context).toByteArray(StandardCharsets.UTF_8))
                    zos.closeEntry()
                    zos.putNextEntry(ZipEntry("rcx.prefs"))
                    zos.write(SharedPreferencesBackup.export(context).toByteArray(StandardCharsets.UTF_8))
                    zos.closeEntry()
                    zos.putNextEntry(ZipEntry("rclone.conf"))
                    ins.copyTo(zos, 32 * 1024)
                    zos.closeEntry()
                    zos.finish()
                }
            }
            val plainZip = baos.toByteArray()
            baos.reset()
            val encrypted = try {
                VaultCrypto.encryptWithPassword(plainZip, password)
            } finally {
                VaultCrypto.zero(plainZip)
            }
            try {
                val outputStream = context.contentResolver.openOutputStream(uri)
                    ?: throw IOException("Could not open destination stream for backup export")
                outputStream.use { os ->
                    os.write(encrypted)
                    os.flush()
                }
            } finally {
                VaultCrypto.zero(encrypted)
            }
        } catch (e: JSONException) {
            throw IOException("Failed to serialize configuration backup", e)
        }
    }

    @Throws(IOException::class)
    fun exportConfigFile(uri: Uri) {
        val configFile = File(rcloneConf)
        val inputStream = context.contentResolver.openInputStream(Uri.fromFile(configFile))
            ?: throw IOException("Could not open source stream for backup export")

        try {
            inputStream.use { ins ->
                val outputStream = context.contentResolver.openOutputStream(uri)
                    ?: throw IOException("Could not open destination stream for backup export")
                outputStream.use { os ->
                    ZipOutputStream(os).use { zos ->
                        zos.putNextEntry(ZipEntry("rcx.json"))
                        zos.write(Exporter.create(context).toByteArray(StandardCharsets.UTF_8))
                        zos.closeEntry()
                        zos.putNextEntry(ZipEntry("rcx.prefs"))
                        zos.write(SharedPreferencesBackup.export(context).toByteArray(StandardCharsets.UTF_8))
                        zos.closeEntry()
                        zos.putNextEntry(ZipEntry("rclone.conf"))
                        ins.copyTo(zos, 32 * 1024)
                        zos.closeEntry()
                        zos.finish()
                    }
                }
            }
        } catch (e: JSONException) {
            throw IOException("Failed to serialize configuration backup", e)
        }
    }

    fun isCompatible(): Boolean {
        if (compatibleCache == true) return true
        synchronized(Rclone::class.java) {
            if (compatibleCache != true) {
                val compatible = checkCompatibility()
                if (compatible) compatibleCache = true
                return compatible
            }
        }
        return true
    }

    private fun checkCompatibility(): Boolean {
        val nativeRcloneBinary = File(context.applicationInfo.nativeLibraryDir, "librclone.so")
        return nativeRcloneBinary.exists() && getRcloneVersion() != "-1"
    }

    @JvmOverloads
    @Throws(JSONException::class)
    fun getProviders(silent: Boolean = false): ArrayList<Provider> {
        val versionCode = BuildConfig.VERSION_CODE
        val file = File(context.cacheDir, "rclone.provider.$versionCode")
        var remotesJSON: JSONArray? = null

        if (file.exists()) {
            val baos = ByteArrayOutputStream()
            try {
                FileInputStream(file).use { inputStream -> inputStream.copyTo(baos, 8192) }
                remotesJSON = JSONArray(String(baos.toByteArray(), StandardCharsets.UTF_8))
            } catch (e: IOException) {
                FLog.e(TAG, "Could not read cached providers, deleting corrupt cache", e)
                file.delete()
            } catch (e: JSONException) {
                FLog.e(TAG, "Corrupt cached providers JSON, deleting cache and regenerating", e)
                file.delete()
            }
        }

        if (remotesJSON == null) {
            val command = createCommand("config", "providers")
            val output = StringBuilder()
            val errOutput = StringBuffer()
            var process: Process? = null
            remotesJSON = try {
                process = getRuntimeProcess(command, getRcloneEnv())
                val errDrainer = startStderrDrainer(process, errOutput)
                BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        output.append(line)
                    }
                }
                process.waitFor()
                try {
                    errDrainer.join(500)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
                if (process.exitValue() != 0) {
                    FLog.e(TAG, "getProviders: exit %d: %s", process.exitValue(), errOutput.toString().trim())
                    if (!silent && Looper.myLooper() == Looper.getMainLooper()) {
                        Toasty.error(context, context.getString(R.string.error_getting_remotes), Toast.LENGTH_SHORT, true).show()
                    }
                    return ArrayList()
                }
                JSONArray(output.toString())
            } catch (e: IOException) {
                process?.destroy()
                FLog.e(TAG, "getProviders: error retrieving providers", e)
                return ArrayList()
            } catch (e: InterruptedException) {
                process?.destroy()
                Thread.currentThread().interrupt()
                FLog.e(TAG, "getProviders: error retrieving providers", e)
                return ArrayList()
            } catch (e: JSONException) {
                process?.destroy()
                FLog.e(TAG, "getProviders: error retrieving providers", e)
                return ArrayList()
            }

            try {
                val tmp = File.createTempFile(file.name, ".tmp", file.parentFile)
                try {
                    val jsonBytes = remotesJSON.toString(4).toByteArray(StandardCharsets.UTF_8)
                    FileOutputStream(tmp).use { fos ->
                        fos.write(jsonBytes)
                        fos.flush()
                        fos.fd.sync()
                    }
                    replaceFileAtomically(tmp, file)
                } finally {
                    if (tmp.exists()) {
                        tmp.delete()
                    }
                }
            } catch (e: IOException) {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    Toasty.error(context, context.getString(R.string.error_getting_remotes), Toast.LENGTH_SHORT, true).show()
                }
                FLog.e(TAG, "Could not save providers to cache!", e)
                return ArrayList()
            }
        }

        val providerItems = ArrayList<Provider>(remotesJSON.length())
        for (i in 0 until remotesJSON.length()) {
            providerItems.add(Provider.newInstance(remotesJSON.getJSONObject(i)))
        }
        return providerItems
    }

    @Throws(JSONException::class)
    fun getProvider(name: String): Provider? = getProviders().firstOrNull { it.name == name }

    companion object {
        private const val TAG = "Rclone"
        const val SYNC_DIRECTION_LOCAL_TO_REMOTE = 1
        const val SYNC_DIRECTION_REMOTE_TO_LOCAL = 2
        const val SERVE_PROTOCOL_HTTP = 1
        const val SERVE_PROTOCOL_WEBDAV = 2
        const val SERVE_PROTOCOL_FTP = 3
        const val SERVE_PROTOCOL_DLNA = 4
        const val RCLONE_CONFIG_NAME_KEY = "rclone_remote_name"

        private const val MAX_ZIP_ENTRY_BYTES = 8L * 1024L * 1024L
        private const val MAX_ZIP_TEXT_CHARS = 4 * 1024 * 1024
        private const val MAX_ERROR_LOG_CHARS = 256 * 1024

        @Volatile
        private var cachedSafPlainPass: String? = null
        @Volatile
        private var cachedSafObscuredPass: String? = null

        @JvmStatic
        fun ensureNoProxyLoopback(rawNoProxy: String): String {
            val parts = rawNoProxy.split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toMutableSet()
            parts.add("localhost")
            parts.add("127.0.0.1")
            parts.add("::1")
            return parts.joinToString(",")
        }

        @JvmStatic
        fun appendSafEnvOverrides(context: Context, envOut: MutableList<String>) {
            val creds = SafAccessProvider.getActiveCredentials() ?: return
            val cached = synchronized(configCacheLock) {
                if (cachedSafPlainPass == creds.password && !cachedSafObscuredPass.isNullOrEmpty()) {
                    cachedSafObscuredPass
                } else {
                    null
                }
            }
            val obscured = cached ?: try {
                obscureDirect(context, creds.password)
            } catch (_: Exception) {
                null
            }?.also { obs ->
                if (obs.isNotEmpty()) {
                    synchronized(configCacheLock) {
                        cachedSafPlainPass = creds.password
                        cachedSafObscuredPass = obs
                    }
                }
            } ?: return
            // rclone v1.76.1 fs.ConfigToEnv keeps hyphens in the remote section name ("LOCAL-SAF").
            envOut.add("RCLONE_CONFIG_LOCAL-SAF_URL=${creds.url}")
            envOut.add("RCLONE_CONFIG_LOCAL-SAF_USER=${creds.user}")
            envOut.add("RCLONE_CONFIG_LOCAL-SAF_PASS=$obscured")
        }

        private fun obscureDirect(context: Context, pass: String): String? {
            val rcloneBin = "${context.applicationInfo.nativeLibraryDir}/librclone.so"
            val tmpDir = context.cacheDir.absolutePath
            val filesDir = context.filesDir.absolutePath
            val baseEnv = arrayOf("TMPDIR=$tmpDir", "HOME=$filesDir", "XDG_CONFIG_HOME=$filesDir", "XDG_CACHE_HOME=$tmpDir")
            val proc = Runtime.getRuntime().exec(arrayOf(rcloneBin, "--ask-password=false", "obscure", "-"), baseEnv)
            val errDrainer = Thread({
                try {
                    proc.errorStream.use { s ->
                        val buf = ByteArray(1024)
                        while (s.read(buf) != -1) {
                        }
                    }
                } catch (_: IOException) {
                }
            }, "rclone-obscure-err").apply { isDaemon = true; start() }
            return try {
                OutputStreamWriter(proc.outputStream, StandardCharsets.UTF_8).use { writer ->
                    writer.write(pass)
                    writer.write('\n'.code)
                    writer.flush()
                }
                val line = BufferedReader(InputStreamReader(proc.inputStream, StandardCharsets.UTF_8)).use { it.readLine() }
                val finished = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    proc.waitFor(3L, java.util.concurrent.TimeUnit.SECONDS)
                } else {
                    proc.waitFor()
                    true
                }
                if (!finished) {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) proc.destroyForcibly() else proc.destroy()
                    return null
                }
                errDrainer.join(500)
                if (proc.exitValue() == 0) line else null
            } catch (_: Exception) {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) proc.destroyForcibly() else proc.destroy()
                null
            }
        }

        private val lsjsonFactory = JsonFactory()
        private data class ConfigStamp(val path: String, val lastModified: Long, val length: Long)

        private val configCacheLock = Any()
        private var configCacheGeneration: Long = 0L
        private var cachedRemoteStamp: ConfigStamp? = null
        private var cachedRemoteTemplates: List<RemoteItem>? = null
        private var cachedEncryptedStamp: ConfigStamp? = null
        private var cachedIsEncrypted: Boolean? = null

        private fun currentConfigStamp(file: File): ConfigStamp? {
            if (!file.exists()) return null
            return ConfigStamp(file.absolutePath, file.lastModified(), file.length())
        }

        @JvmStatic
        fun currentConfigCacheGeneration(): Long = synchronized(configCacheLock) { configCacheGeneration }

        @JvmStatic
        fun invalidateConfigCache() {
            synchronized(configCacheLock) {
                configCacheGeneration++
                cachedRemoteStamp = null
                cachedRemoteTemplates = null
                cachedEncryptedStamp = null
                cachedIsEncrypted = null
            }
        }

        @Volatile
        private var compatibleCache: Boolean? = null
        @Volatile
        private var safDAVServer: SafDAVServer? = null

        @JvmStatic
        fun redactEnv(env: Array<String>?): Array<String> {
            if (env == null) return emptyArray()
            return Array(env.size) { i ->
                val entry = env[i]
                val upper = entry.uppercase(Locale.ROOT)
                if (upper.startsWith("RCLONE_CONFIG_PASS=") ||
                    upper.startsWith("RCLONE_RC_PASS=") ||
                    upper.startsWith("RCLONE_PASS=") ||
                    (upper.startsWith("RCLONE_CONFIG_") && (upper.contains("_PASS=") || upper.contains("_SECRET=") || upper.contains("_TOKEN="))) ||
                    upper.contains("_PROXY=")
                ) {
                    "${entry.substring(0, entry.indexOf('=') + 1)}***REDACTED***"
                } else {
                    entry
                }
            }
        }

        @JvmStatic
        @Suppress("DEPRECATION")
        fun getLocalRemotePathPrefix(item: RemoteItem, context: Context): String {
            if (item.isPathAlias) return ""
            return if (Build.VERSION.SDK_INT > Build.VERSION_CODES.Q) {
                val extDir = context.getExternalFilesDir(null)
                if (extDir != null) {
                    extDir.absolutePath
                } else {
                    val fallbackLocal = File(context.filesDir, "fallback-local")
                    if (!fallbackLocal.exists() && !fallbackLocal.mkdir()) {
                        throw IllegalStateException()
                    }
                    fallbackLocal.absolutePath
                }
            } else {
                Environment.getExternalStorageDirectory().absolutePath
            }
        }
    }
}
