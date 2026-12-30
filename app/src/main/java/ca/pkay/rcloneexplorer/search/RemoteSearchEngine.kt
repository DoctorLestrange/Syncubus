package ca.pkay.rcloneexplorer.search

import android.content.Context
import android.webkit.MimeTypeMap
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.util.FLog
import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonToken
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Streaming, cancellable recursive search engine backed by `rclone lsjson --recursive`.
 *
 * Uses Jackson's streaming JsonParser so large remotes never load the entire JSON array
 * into memory, drains stderr in parallel to prevent pipe deadlocks, and enforces per-remote
 * timeouts and result caps.
 */
class RemoteSearchEngine(private val context: Context) {

    enum class ItemFilter {
        BOTH, FILES_ONLY, FOLDERS_ONLY
    }

    data class SearchOptions(
        val query: String,
        val filter: ItemFilter = ItemFilter.BOTH,
        val maxResultsPerRemote: Int = DEFAULT_MAX_PER_REMOTE,
        val maxTotalResults: Int = DEFAULT_MAX_TOTAL,
        val timeoutSeconds: Long = DEFAULT_TIMEOUT_SECONDS
    )

    data class RemoteSearchOutcome(
        val remote: RemoteItem,
        val matchCount: Int,
        val truncated: Boolean,
        val timedOut: Boolean,
        val errorMessage: String? = null
    )

    interface SearchCallback {
        fun onMatch(item: FileItem, relativeParentPath: String)
        fun onRemoteComplete(outcome: RemoteSearchOutcome)
        fun onAllComplete(totalMatches: Int, cancelled: Boolean)
    }

    companion object {
        private const val TAG = "RemoteSearchEngine"
        const val DEFAULT_MAX_PER_REMOTE = 200
        const val DEFAULT_MAX_TOTAL = 500
        const val DEFAULT_TIMEOUT_SECONDS = 45L

        private val jsonFactory = JsonFactory()
        private val globalActiveProcesses: MutableSet<Process> =
            java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())

        @JvmStatic
        fun cancelAll() {
            val snapshot = ArrayList(globalActiveProcesses)
            for (proc in snapshot) {
                try {
                    proc.destroy()
                } catch (_: Exception) {
                }
            }
            globalActiveProcesses.clear()
        }

        private val watchdogExecutor: ScheduledExecutorService =
            Executors.newSingleThreadScheduledExecutor { r ->
                Thread(r, "search-watchdog").apply { isDaemon = true }
            }

        fun matchesQuery(
            name: String,
            path: String,
            isDir: Boolean,
            normalizedQuery: String,
            filter: ItemFilter
        ): Boolean {
            when (filter) {
                ItemFilter.FILES_ONLY -> if (isDir) return false
                ItemFilter.FOLDERS_ONLY -> if (!isDir) return false
                ItemFilter.BOTH -> Unit
            }
            if (normalizedQuery.isEmpty()) return false
            return name.contains(normalizedQuery, ignoreCase = true) ||
                path.contains(normalizedQuery, ignoreCase = true)
        }

        fun extractParentPath(fullRelativePath: String): String {
            val trimmed = fullRelativePath.trim('/')
            val lastSlash = trimmed.lastIndexOf('/')
            return if (lastSlash > 0) trimmed.substring(0, lastSlash) else ""
        }
    }

    private val activeProcesses = mutableSetOf<Process>()
    @Volatile
    private var activeCancelToken = AtomicBoolean(false)
    private var executor = Executors.newFixedThreadPool(1)

    @Synchronized
    fun cancel() {
        activeCancelToken.set(true)
        activeProcesses.forEach { proc ->
            try {
                proc.destroy()
            } catch (_: Exception) {
            }
        }
        activeProcesses.clear()
        executor.shutdownNow()
    }

    fun isCancelled(): Boolean = activeCancelToken.get()

    /**
     * Searches a single directory recursively (used by FileExplorerFragment).
     */
    fun searchDirectory(
        remote: RemoteItem,
        basePath: String,
        startAtRoot: Boolean,
        options: SearchOptions,
        callback: SearchCallback
    ) {
        searchRemotes(
            targets = listOf(Triple(remote, basePath, startAtRoot)),
            options = options,
            callback = callback
        )
    }

    /**
     * Searches multiple remotes concurrently with bounded parallelism (used by GlobalSearchActivity).
     */
    fun searchRemotes(
        targets: List<Triple<RemoteItem, String, Boolean>>,
        options: SearchOptions,
        callback: SearchCallback
    ) {
        cancel()
        val trimmedQuery = options.query.trim()
        if (trimmedQuery.isEmpty() || targets.isEmpty()) {
            callback.onAllComplete(0, false)
            return
        }

        val normalizedQuery = trimmedQuery.lowercase(Locale.ROOT)
        // Fresh token per search so stale workers from a previous cancelled search can never un-cancel.
        val runCancelled = AtomicBoolean(false)
        val poolSize = targets.size.coerceIn(1, 3)
        val pool = Executors.newFixedThreadPool(poolSize)
        val totalMatches = AtomicInteger(0)
        val remaining = AtomicInteger(targets.size)

        synchronized(this) {
            activeCancelToken = runCancelled
            executor = pool
            targets.forEach { (remote, basePath, startAtRoot) ->
                try {
                    pool.execute {
                        try {
                            val outcome = searchSingleTarget(
                                remote = remote,
                                basePath = basePath,
                                startAtRoot = startAtRoot,
                                normalizedQuery = normalizedQuery,
                                options = options,
                                totalMatches = totalMatches,
                                runCancelled = runCancelled,
                                callback = callback
                            )
                            callback.onRemoteComplete(outcome)
                        } finally {
                            if (remaining.decrementAndGet() == 0) {
                                try {
                                    callback.onAllComplete(totalMatches.get(), runCancelled.get())
                                } finally {
                                    pool.shutdown()
                                }
                            }
                        }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    if (remaining.decrementAndGet() == 0) {
                        try {
                            callback.onAllComplete(totalMatches.get(), true)
                        } finally {
                            pool.shutdown()
                        }
                    }
                }
            }
        }
    }

    private fun searchSingleTarget(
        remote: RemoteItem,
        basePath: String,
        startAtRoot: Boolean,
        normalizedQuery: String,
        options: SearchOptions,
        totalMatches: AtomicInteger,
        runCancelled: AtomicBoolean,
        callback: SearchCallback
    ): RemoteSearchOutcome {
        if (runCancelled.get() || totalMatches.get() >= options.maxTotalResults) {
            return RemoteSearchOutcome(remote, 0, truncated = false, timedOut = false)
        }

        val rclone = Rclone(context)
        val process: Process = try {
            rclone.startRecursiveListingProcess(remote, basePath, startAtRoot)
                ?: return RemoteSearchOutcome(remote, 0, false, false, "Could not start remote")
        } catch (e: IOException) {
            FLog.e(TAG, "Failed to start search on ${remote.name}", e)
            return RemoteSearchOutcome(remote, 0, false, false, e.message ?: "IO error")
        }

        synchronized(this) {
            if (runCancelled.get() || ca.pkay.rcloneexplorer.security.VaultManager.isLocked(context)) {
                destroyProcess(process)
                return RemoteSearchOutcome(remote, 0, false, false)
            }
            activeProcesses.add(process)
        }
        globalActiveProcesses.add(process)
        if (ca.pkay.rcloneexplorer.security.VaultManager.isLocked(context) || runCancelled.get()) {
            globalActiveProcesses.remove(process)
            synchronized(this) { activeProcesses.remove(process) }
            destroyProcess(process)
            return RemoteSearchOutcome(remote, 0, false, false)
        }

        val timedOut = AtomicBoolean(false)
        val watchdogFuture = watchdogExecutor.schedule({
            if (isAlive(process)) {
                timedOut.set(true)
                process.destroy()
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    try {
                        if (!process.waitFor(300, TimeUnit.MILLISECONDS)) {
                            process.destroyForcibly()
                        }
                    } catch (_: InterruptedException) {
                        process.destroyForcibly()
                        Thread.currentThread().interrupt()
                    }
                }
            }
        }, options.timeoutSeconds, TimeUnit.SECONDS)

        val stderrBuilder = StringBuffer()
        val stderrDrainer = Thread {
            try {
                BufferedReader(InputStreamReader(process.errorStream, StandardCharsets.UTF_8)).use { err ->
                    var line: String?
                    while (err.readLine().also { line = it } != null) {
                        if (stderrBuilder.length < 2048) {
                            stderrBuilder.append(line).append('\n')
                        }
                    }
                }
            } catch (_: IOException) {
            }
        }.apply {
            isDaemon = true
            start()
        }

        var matchCount = 0
        var truncated = false
        var errorMsg: String? = null
        val normalizedBase = basePath.trimEnd('/')
        val isRoot = normalizedBase == "//${remote.name}" || normalizedBase.isEmpty()

        try {
            BufferedInputStream(process.inputStream, 32 * 1024).use { stream ->
                jsonFactory.createParser(stream).use { parser ->
                    if (parser.nextToken() == JsonToken.START_ARRAY) {
                        while (!runCancelled.get() && parser.nextToken() == JsonToken.START_OBJECT) {
                            if (totalMatches.get() >= options.maxTotalResults) {
                                truncated = true
                                process.destroy()
                                break
                            }
                            var entryPath = ""
                            var entryName = ""
                            var entrySize = 0L
                            var entryModTime = ""
                            var entryIsDir = false
                            var entryMime = ""

                            while (true) {
                                val nextToken = parser.nextToken() ?: break
                                if (nextToken == JsonToken.END_OBJECT) break
                                val field = parser.currentName ?: continue
                                if (parser.nextToken() == null) break
                                when (field) {
                                    "Path" -> entryPath = parser.valueAsString ?: ""
                                    "Name" -> entryName = parser.valueAsString ?: ""
                                    "Size" -> entrySize = parser.getValueAsLong(0L)
                                    "ModTime" -> entryModTime = parser.valueAsString ?: ""
                                    "IsDir" -> entryIsDir = parser.getValueAsBoolean(false)
                                    "MimeType" -> entryMime = parser.valueAsString ?: ""
                                    else -> parser.skipChildren()
                                }
                            }
                            if (entryName.isEmpty() && entryPath.isNotEmpty()) {
                                entryName = entryPath.substringAfterLast('/')
                            }

                            if (matchesQuery(entryName, entryPath, entryIsDir, normalizedQuery, options.filter)) {
                                if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeRelativePath(entryPath)) {
                                    continue
                                }
                                if (matchCount >= options.maxResultsPerRemote || totalMatches.incrementAndGet() > options.maxTotalResults) {
                                    if (matchCount < options.maxResultsPerRemote) {
                                        totalMatches.decrementAndGet()
                                    }
                                    truncated = true
                                    destroyProcess(process)
                                    break
                                }
                                val dotIndex = entryName.lastIndexOf('.')
                                if (
                                    !entryIsDir &&
                                    (remote.isCrypt || entryMime.isBlank() || entryMime == "application/octet-stream") &&
                                    dotIndex > 0 && dotIndex < entryName.length - 1
                                ) {
                                    val ext = entryName.substring(dotIndex + 1).lowercase(Locale.ROOT)
                                    MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let {
                                        entryMime = it
                                    }
                                }
                                val fullPath = if (isRoot) entryPath else "$normalizedBase/$entryPath"
                                val item = FileItem(
                                    remote,
                                    fullPath,
                                    entryName,
                                    entrySize,
                                    entryModTime,
                                    entryMime,
                                    entryIsDir,
                                    startAtRoot
                                )
                                matchCount++
                                callback.onMatch(item, extractParentPath(entryPath))
                            }
                        }
                    }
                }
            }
            if (!truncated && !runCancelled.get()) {
                process.waitFor()
                val exit = process.exitValue()
                // Exit code 6 on local/alias remotes represents unreadable system folders (.android_secure)
                @Suppress("DEPRECATION")
                if (exit != 0 && !(exit == 6 && remote.isRemoteType(RemoteItem.LOCAL, RemoteItem.ALIAS)) && !timedOut.get()) {
                    try {
                        stderrDrainer.join(500)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                    val errText = stderrBuilder.toString().trim()
                    errorMsg = if (errText.isNotEmpty()) errText.lineSequence().last() else "Exit code $exit"
                }
            }
        } catch (e: IOException) {
            if (!runCancelled.get() && !truncated && !timedOut.get()) {
                FLog.e(TAG, "Stream error searching ${remote.name}", e)
                errorMsg = e.message ?: "Read error"
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            watchdogFuture.cancel(false)
            destroyProcess(process)
            try {
                stderrDrainer.join(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            synchronized(this) {
                activeProcesses.remove(process)
            }
            globalActiveProcesses.remove(process)
        }

        return RemoteSearchOutcome(
            remote = remote,
            matchCount = matchCount,
            truncated = truncated,
            timedOut = timedOut.get(),
            errorMessage = errorMsg
        )
    }

    private fun destroyProcess(process: Process) {
        try {
            process.destroy()
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                if (!process.waitFor(250L, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly()
                }
            }
        } catch (_: InterruptedException) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                process.destroyForcibly()
            }
            Thread.currentThread().interrupt()
        } catch (_: Exception) {
        }
    }

    private fun isAlive(process: Process): Boolean {
        return try {
            process.exitValue()
            false
        } catch (_: IllegalThreadStateException) {
            true
        }
    }
}
