package ca.pkay.rcloneexplorer

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.StrictMode
import android.util.Base64
import android.util.SparseArray
import androidx.annotation.IntDef
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.SharedHttpClient
import ca.pkay.rcloneexplorer.util.Rfc3339Deserializer
import com.fasterxml.jackson.annotation.JsonAutoDetect
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.PropertyAccessor
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.databind.annotation.JsonDeserialize
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.UnsupportedEncodingException
import java.net.ServerSocket
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.BlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Rclone command runner using rc/rcd. Backbone for [VirtualContentProvider].
 */
class RcloneRcd(
    private val context: Context,
    internal val jobsUpdateHandler: JobsUpdateHandler?
) {
    @Retention(AnnotationRetention.SOURCE)
    @IntDef(RUNNING, EXITED, ERROR)
    annotation class ProcessState

    private val mapper: ObjectMapper = ObjectMapper().apply {
        configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false)
        configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        setVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.NON_PRIVATE)
    }

    private val configPath: String = "${context.filesDir.path}/rclone.conf"
    private val rclone: String = "${context.applicationInfo.nativeLibraryDir}/librclone.so"
    @Volatile
    private var rcd: Process? = null
    @Volatile
    private var stopped: Boolean = false
    private val mainThreadLock = Object()
    private val localDispatcher = okhttp3.Dispatcher()

    internal val pendingJobs: BlockingQueue<Int> = LinkedBlockingQueue()
    internal val jobsHandlers: ConcurrentHashMap<Int, JobStatusHandler> = ConcurrentHashMap()
    internal val lastStatus: ConcurrentHashMap<Int, JobStatusResponse> = ConcurrentHashMap()
    private val jobRetryCounts: ConcurrentHashMap<Int, Int> = ConcurrentHashMap()
    private val jobMonitorService: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()

    private var jobsUpdateFuture: ScheduledFuture<*>? = null
    @Volatile
    private var port: Int = 0
    @Volatile
    private var rcUser: String = "admin"
    @Volatile
    private var rcPass: String = initPass()
    @Volatile
    private var mainHandler: Handler? = null
    @Volatile
    private var okHttpClient: OkHttpClient? = null

    fun startRcd() {
        try {
            FLog.d(TAG, "startRcd: starting rclone process")
            rcUser = "u_${initPass().take(12)}"
            rcPass = initPass()
            okHttpClient = null
            port = nextAvailablePort()
            val addr = "127.0.0.1:$port"
            val logsDir = File(context.filesDir, "logs").apply { mkdirs() }
            val logFile = "${logsDir.absolutePath}/rcd.log"
            val pref = PreferenceManager.getDefaultSharedPreferences(context)
            // Enforce size rotation on rcd.log before spawning rcd.
            val logFileObj = File(logFile)
            if (logFileObj.exists() && logFileObj.length() > 5L * 1024L * 1024L) {
                logFileObj.delete()
            }
            val parameters = mutableListOf(
                rclone,
                "--ask-password=false",
                "--config", configPath,
                "--rc-addr", addr
            )
            val loggingEnabled = pref.getBoolean(context.getString(R.string.pref_key_logs), false)
            if (loggingEnabled) {
                // Never use --dump headers so rcPass and upstream OAuth bearer tokens aren't written to disk.
                parameters.addAll(listOf("--log-file", logFile, "-v"))
            }
            parameters.add("rcd")
            val env = getEnv().toMutableList().apply {
                add("RCLONE_RC_USER=$rcUser")
                add("RCLONE_RC_PASS=$rcPass")
            }.toTypedArray()
            val proc = Runtime.getRuntime().exec(parameters.toTypedArray(), env)
            rcd = proc
            drainStream(proc.inputStream)
            drainStream(proc.errorStream)
        } catch (e: IOException) {
            FLog.e(TAG, "startRcd: error", e)
            throw RuntimeException(e)
        }
        jobsUpdateFuture = jobMonitorService.scheduleWithFixedDelay(PendingRcloneJobs(), 0, 1, TimeUnit.SECONDS)
    }

    fun getEnv(): Array<String> {
        val environmentValues = ArrayList<String>()
        val pref = PreferenceManager.getDefaultSharedPreferences(context)

        val proxyEnabled = pref.getBoolean(context.getString(R.string.pref_key_use_proxy), false)
        if (proxyEnabled) {
            val rawNoProxy = pref.getString(context.getString(R.string.pref_key_no_proxy_hosts), "localhost,127.0.0.1,::1") ?: "localhost,127.0.0.1,::1"
            val noProxy = Rclone.ensureNoProxyLoopback(rawNoProxy)
            val protocol = pref.getString(context.getString(R.string.pref_key_proxy_protocol), "http") ?: "http"
            val host = pref.getString(context.getString(R.string.pref_key_proxy_host), "localhost") ?: "localhost"
            val user = pref.getString(context.getString(R.string.pref_key_proxy_username), "") ?: ""
            val pass = pref.getString(context.getString(R.string.pref_key_proxy_password), "") ?: ""
            val proxyPort = pref.getInt(context.getString(R.string.pref_key_proxy_port), 8080)
            if (ca.pkay.rcloneexplorer.security.SecurityUtils.isValidProxyConfig(protocol, host, proxyPort)) {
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
                val url = "${protocol.lowercase()}://$auth$hostFormatted:$proxyPort"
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
        try {
            if (PreferenceManager.getDefaultSharedPreferences(context)
                    .getBoolean(context.getString(R.string.pref_key_enable_saf), false)
            ) {
                io.github.x0b.safdav.SafAccessProvider.getServer(context)
            }
        } catch (_: Exception) {
        }
        Rclone.appendSafEnvOverrides(context, environmentValues)
        return environmentValues.toTypedArray()
    }

    fun stopRcd() {
        stopped = true
        rcd?.let {
            FLog.d(TAG, "Stopping Rclone")
            it.destroy()
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                try {
                    if (!it.waitFor(500L, TimeUnit.MILLISECONDS)) {
                        it.destroyForcibly()
                    }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    it.destroyForcibly()
                }
            }
        }
        jobsUpdateFuture?.cancel(true)
        jobMonitorService.shutdownNow()
        val cancelled = JobStatusResponse().apply {
            finished = true
            success = false
            error = "RCD service stopped"
        }
        val iter = jobsHandlers.entries.iterator()
        while (iter.hasNext()) {
            val (jobId, handler) = iter.next()
            iter.remove()
            mainThread(handler, JobStatusResponse().apply {
                id = jobId
                finished = true
                success = false
                error = cancelled.error
            })
        }
        pendingJobs.clear()
        // Only cancel RcloneRcd's own calls via its dedicated Dispatcher; never shut down
        // SharedHttpClient.base's shared Dispatcher or ConnectionPool.
        localDispatcher.cancelAll()
        okHttpClient = null
    }

    val isAlive: Boolean
        get() = !(rcd == null || stopped || getProcessState() != RUNNING)

    fun hasCrashed(): Boolean = rcd != null && getProcessState() == ERROR

    @ProcessState
    private fun getProcessState(): Int {
        val proc = rcd ?: return EXITED
        return try {
            if (proc.exitValue() != 0) ERROR else EXITED
        } catch (e: IllegalThreadStateException) {
            RUNNING
        }
    }

    private fun remoteNameAsFs(remoteName: String): String {
        var result = "$remoteName:"
        if (!result.endsWith(':')) {
            result += ':'
        }
        return result
    }

    private fun pathAsPath(remoteName: String, path: String): String =
        if (path == "//$remoteName") path.substring(remoteName.length + 2) else path

    private fun <T : RcOpResponse> performRcCall(method: String, params: RcOpParam, responseType: Class<T>): T {
        return if (Looper.myLooper() == Looper.getMainLooper()) {
            val previous = StrictMode.getThreadPolicy()
            synchronized(mainThreadLock) {
                StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().permitNetwork().build())
                try {
                    performRcCallInternal(method, params, null, responseType)
                } finally {
                    StrictMode.setThreadPolicy(previous)
                }
            }
        } else {
            performRcCallInternal(method, params, null, responseType)
        }
    }

    private fun <T> performRcCall(method: String, params: RcOpParam, typeReference: TypeReference<T>): T {
        return if (Looper.myLooper() == Looper.getMainLooper()) {
            val previous = StrictMode.getThreadPolicy()
            synchronized(mainThreadLock) {
                if (method != "config/dump") {
                    FLog.w(TAG, "Main thread used for rcd call, method=%s", RuntimeException(), method)
                }
                StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().permitNetwork().build())
                try {
                    performRcCallInternal(method, params, typeReference, null)
                } finally {
                    StrictMode.setThreadPolicy(previous)
                }
            }
        } else {
            performRcCallInternal(method, params, typeReference, null)
        }
    }

    @Synchronized
    private fun prepareClient(): OkHttpClient {
        val currentPort = port
        val credential = Credentials.basic(rcUser, rcPass)
        fun isExpectedTarget(url: HttpUrl): Boolean =
            url.scheme == "http" && url.host == "127.0.0.1" && url.port == currentPort

        return okHttpClient ?: SharedHttpClient.base.newBuilder()
            .dispatcher(localDispatcher)
            .proxy(java.net.Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request()
                val authed = if (isExpectedTarget(req.url) && req.header("Authorization") == null) {
                    req.newBuilder().header("Authorization", credential).build()
                } else {
                    req
                }
                chain.proceed(authed)
            }
            .authenticator { _, response ->
                // Never send rc credentials to any host/port other than our local rcd instance.
                if (!isExpectedTarget(response.request.url) || response.request.header("Authorization") != null) {
                    null
                } else {
                    response.request.newBuilder().header("Authorization", credential).build()
                }
            }
            .build()
            .also { okHttpClient = it }
    }

    private fun <T> performRcCallInternal(
        method: String,
        params: RcOpParam,
        typeReference: TypeReference<T>?,
        responseType: Class<T>?,
        timeoutMs: Long? = null
    ): T {
        val currentPort = port
        if (stopped || currentPort <= 0) {
            throw RcdIOException(IOException("RCD is not running"))
        }
        val baseClient = prepareClient()
        val client = if (timeoutMs != null) {
            val clamped = timeoutMs.coerceAtLeast(100L)
            baseClient.newBuilder()
                .connectTimeout(clamped, TimeUnit.MILLISECONDS)
                .readTimeout(clamped, TimeUnit.MILLISECONDS)
                .callTimeout(clamped, TimeUnit.MILLISECONDS)
                .build()
        } else {
            baseClient
        }
        val url = HttpUrl.Builder()
            .scheme("http")
            .host("127.0.0.1")
            .port(currentPort)
            .addPathSegments(method)
            .build()
        val callParams = try {
            mapper.writeValueAsBytes(params)
        } catch (e: JsonProcessingException) {
            val response = ErrorResponse().apply {
                operation = method
                error = e.message
            }
            throw RcdOpException(response)
        }
        val body = callParams.toRequestBody(JSON)
        val request = Request.Builder().url(url).post(body).build()

        try {
            client.newCall(request).execute().use { response ->
                val responseBody = response.body ?: throw RcdIOException(IOException("Empty response body"))
                try {
                    if (response.code >= 400) {
                        val rawError = responseBody.string()
                        val error = try {
                            mapper.readValue(rawError, ErrorResponse::class.java)
                        } catch (_: JsonProcessingException) {
                            ErrorResponse().apply {
                                operation = method
                                status = response.code
                                error = rawError.trim().take(256).ifEmpty { "HTTP ${response.code}" }
                            }
                        }
                        throw RcdOpException(error)
                    }
                    return if (typeReference != null) {
                        mapper.readValue(responseBody.byteStream(), typeReference)
                    } else {
                        mapper.readValue(responseBody.byteStream(), responseType!!)
                    }
                } catch (e: JsonProcessingException) {
                    FLog.e(TAG, "performRcCall: ", e)
                    throw RcdIOException(IOException("Malformed RCD response", e))
                }
            }
        } catch (e: IOException) {
            throw RcdIOException(e)
        }
    }

    private class RunJobStatusHandler(
        private val handler: JobStatusHandler,
        private val response: JobStatusResponse
    ) : Runnable {
        override fun run() {
            handler.handleJobStatus(response)
        }
    }

    internal inner class PendingRcloneJobs : Runnable {
        override fun run() {
            FLog.v(TAG, "pendingRcloneJobs: waiting for new job")
            try {
                val jobId = pendingJobs.take()
                pendingJobs.add(jobId)
            } catch (e: InterruptedException) {
                FLog.d(TAG, "pendingRcloneJobs: interrupted, exiting")
                return
            }
            FLog.v(TAG, "pendingRcloneJobs: checking status")
            val pending = ArrayList<Int>()
            while (!stopped) {
                val jobId = pendingJobs.poll() ?: break
                FLog.v(TAG, "checking job: $jobId")
                var response: JobStatusResponse? = null
                try {
                    response = getJobStatus(jobId)
                    if (stopped) return
                    lastStatus[jobId] = response
                    jobRetryCounts.remove(jobId)
                } catch (e: RcdIOException) {
                    FLog.e(TAG, "job I/O error: ", e)
                    if (stopped) return
                    val retries = (jobRetryCounts[jobId] ?: 0) + 1
                    if (!isAlive || retries >= MAX_JOB_STATUS_RETRIES) {
                        jobRetryCounts.remove(jobId)
                        val failed = JobStatusResponse().apply {
                            id = jobId
                            finished = true
                            success = false
                            error = e.error
                        }
                        lastStatus[jobId] = failed
                        jobsHandlers.remove(jobId)?.let { mainThread(it, failed) }
                        continue
                    }
                    jobRetryCounts[jobId] = retries
                } catch (e: RcdOpException) {
                    FLog.e(TAG, "job error: ", e)
                    if (stopped) return
                    val retries = (jobRetryCounts[jobId] ?: 0) + 1
                    if (e.error == "job not found" || retries >= MAX_JOB_STATUS_RETRIES) {
                        jobRetryCounts.remove(jobId)
                        val failed = JobStatusResponse().apply {
                            id = jobId
                            finished = true
                            success = false
                            error = e.error
                        }
                        lastStatus[jobId] = failed
                        jobsHandlers.remove(jobId)?.let { mainThread(it, failed) }
                        continue
                    }
                    jobRetryCounts[jobId] = retries
                }
                if (response == null) {
                    pending.add(jobId)
                    continue
                }
                if (response.finished) {
                    val handler = jobsHandlers.remove(jobId)
                    if (handler != null) {
                        FLog.v(TAG, "job finished: $jobId")
                        mainThread(handler, response)
                    }
                } else {
                    FLog.v(TAG, "job running: $jobId")
                    pending.add(jobId)
                }
            }
            if (stopped) return
            pendingJobs.addAll(pending)
            // Keep status map bounded for long-lived sessions
            if (lastStatus.size > 200) {
                val toRemove = lastStatus.entries
                    .filter { it.value.finished }
                    .sortedBy { it.value.endTime }
                    .take(lastStatus.size - 100)
                for ((id, _) in toRemove) {
                    lastStatus.remove(id)
                }
            }
            if (stopped) return
            jobsUpdateHandler?.let { handler ->
                val snapshot = SparseArray<JobStatusResponse>(lastStatus.size)
                for ((id, st) in lastStatus.entries) {
                    snapshot.put(id, st)
                }
                mainThread { handler.onRcdJobsUpdate(snapshot) }
            }
        }
    }

    internal fun mainThread(handler: JobStatusHandler, response: JobStatusResponse) {
        if (handler is DirectJobStatusHandler) {
            handler.handleJobStatus(response)
        } else {
            mainThread(RunJobStatusHandler(handler, response))
        }
    }

    interface DirectJobStatusHandler : JobStatusHandler

    internal fun mainThread(runnable: Runnable) {
        val h = mainHandler ?: Handler(Looper.getMainLooper()).also { mainHandler = it }
        h.post(runnable)
    }

    fun hasPendingJobs(): Boolean = pendingJobs.isNotEmpty() || jobsHandlers.isNotEmpty()

    interface JobsUpdateHandler {
        fun onRcdJobsUpdate(status: SparseArray<JobStatusResponse>)
    }

    //
    // Rclone rc API
    //

    fun cacheExpire(directoryPath: String, deleteData: Boolean) {
        performRcCall(
            "cache/expire",
            CacheExpireRcOpParam(directoryPath, if (deleteData) true else null),
            EmptyOkResponse::class.java
        )
    }

    fun cacheFetch(file: String, chunks: String) {
        performRcCall("cache/fetch", CacheFetchRcOpParam(chunks, file), EmptyOkResponse::class.java)
    }

    fun createConfig(name: String, type: String, keyValue: HashMap<String, String>) {
        performRcCall("config/create", ConfigCreateRcOpParam(name, type, keyValue), EmptyOkResponse::class.java)
    }

    fun configListremotes(): ListRemotesResponse =
        performRcCall("config/listremotes", NoParamRcOpParam(), ListRemotesResponse::class.java)

    fun configDump(): Map<String, ConfigDumpRemote> =
        performRcCall("config/dump", NoParamRcOpParam(), object : TypeReference<Map<String, ConfigDumpRemote>>() {})

    @Throws(RcdIOException::class)
    @JvmOverloads
    fun isOnline(timeoutMs: Long = 1000L) {
        performRcCallInternal("rc/noopauth", NoParamRcOpParam(), null, EmptyOkResponse::class.java, timeoutMs)
    }

    private fun registerJob(jobId: Int, handler: JobStatusHandler) {
        jobsHandlers[jobId] = handler
        if (stopped) {
            jobsHandlers.remove(jobId)?.let { h ->
                mainThread(h, JobStatusResponse().apply {
                    id = jobId
                    finished = true
                    success = false
                    error = "RCD service stopped"
                })
            }
            return
        }
        pendingJobs.add(jobId)
    }

    fun sync(srcFs: String, dstFs: String, handler: JobStatusHandler) {
        val response = performRcCall("sync/sync", SyncRcOpParam(srcFs, dstFs), JobIdResponse::class.java)
        registerJob(response.jobid, handler)
    }

    fun copy(srcFs: String, dstFs: String, handler: JobStatusHandler) {
        val response = performRcCall("sync/copy", CopyRcOpParam(srcFs, dstFs), JobIdResponse::class.java)
        registerJob(response.jobid, handler)
    }

    fun copyFile(
        srcRemoteName: String,
        srcPath: String,
        dstRemoteName: String,
        dstPath: String,
        handler: JobStatusHandler
    ) {
        val response = performRcCall(
            "operations/copyfile",
            CopyFileRcOpParam(
                pathAsPath(srcRemoteName, srcPath),
                remoteNameAsFs(srcRemoteName),
                pathAsPath(dstRemoteName, dstPath),
                remoteNameAsFs(dstRemoteName)
            ),
            JobIdResponse::class.java
        )
        registerJob(response.jobid, handler)
    }

    fun move(srcFs: String, dstFs: String, handler: JobStatusHandler) {
        val response = performRcCall("sync/move", MoveRcOpParam(srcFs, dstFs, true), JobIdResponse::class.java)
        registerJob(response.jobid, handler)
    }

    fun list(remoteName: String, path: String): Array<ListItem>? {
        val response = performRcCall(
            "operations/list",
            ListRcOpParam(remoteNameAsFs(remoteName), pathAsPath(remoteName, path)),
            ListRcOpResponse::class.java
        )
        return response.list
    }

    fun getJobStatus(jobId: Int): JobStatusResponse =
        performRcCall("job/status", JobStatusRcOpParam(jobId), JobStatusResponse::class.java)

    fun listJobs(): JobListResponse =
        performRcCall("job/list", NoParamRcOpParam(), JobListResponse::class.java)

    fun getStorageUsage(remoteName: String): AboutResponse =
        performRcCall("operations/about", AboutRcOpParam(remoteNameAsFs(remoteName)), AboutResponse::class.java)

    fun delete(fs: String) {
        performRcCall("operations/delete", DeleteRcOpParam(fs), EmptyOkResponse::class.java)
    }

    fun deleteFile(remoteName: String, path: String, handler: JobStatusHandler) {
        val response = performRcCall(
            "operations/deletefile",
            DeleteFileRcOpParam(remoteNameAsFs(remoteName), pathAsPath(remoteName, path)),
            JobIdResponse::class.java
        )
        registerJob(response.jobid, handler)
    }

    fun purge(remoteName: String, path: String, handler: JobStatusHandler) {
        val response = performRcCall(
            "operations/purge",
            PurgeRcOpParam(remoteNameAsFs(remoteName), pathAsPath(remoteName, path)),
            JobIdResponse::class.java
        )
        registerJob(response.jobid, handler)
    }

    fun getFsInfo(remoteName: String): FsInfoRcOpResponse =
        performRcCall("operations/fsinfo", FsInfoRcOpParam(remoteNameAsFs(remoteName)), FsInfoRcOpResponse::class.java)

    fun mkDir(remoteName: String, path: String) {
        performRcCall(
            "operations/mkdir",
            MkDirRcOpParam(remoteNameAsFs(remoteName), pathAsPath(remoteName, path)),
            EmptyOkResponse::class.java
        )
    }

    fun moveFile(
        srcRemoteName: String,
        srcPath: String,
        dstRemoteName: String,
        dstPath: String,
        handler: JobStatusHandler
    ) {
        val response = performRcCall(
            "operations/movefile",
            MoveFileRcOpParam(
                remoteNameAsFs(srcRemoteName),
                pathAsPath(srcRemoteName, srcPath),
                remoteNameAsFs(dstRemoteName),
                pathAsPath(dstRemoteName, dstPath)
            ),
            JobIdResponse::class.java
        )
        registerJob(response.jobid, handler)
    }

    fun getPublicLink(remoteName: String, path: String): String? {
        val response = performRcCall(
            "operations/publiclink",
            PublicLinkRcOpParam(remoteNameAsFs(remoteName), pathAsPath(remoteName, path)),
            PublicLinkRcOpResponse::class.java
        )
        return response.url
    }

    fun rmDir(remoteName: String, path: String) {
        performRcCall(
            "operations/rmdir",
            RmDirRcOpParam(remoteNameAsFs(remoteName), pathAsPath(remoteName, path)),
            EmptyOkResponse::class.java
        )
    }

    fun rmDirs(remoteName: String, path: String) {
        performRcCall(
            "operations/rmdirs",
            RmDirsRcOpParam(remoteNameAsFs(remoteName), pathAsPath(remoteName, path)),
            EmptyOkResponse::class.java
        )
    }

    //
    // Operation Parameter Classes
    //

    private class NoParamRcOpParam : RcOpParam

    private class CacheExpireRcOpParam(
        @JvmField var remote: String,
        @JvmField @field:JsonInclude(JsonInclude.Include.NON_NULL) var withData: Boolean? = null
    ) : RcOpParam
    private class CacheFetchRcOpParam(@JvmField var chunks: String, @JvmField var file: String) : RcOpParam
    private class ConfigCreateRcOpParam(
        @JvmField var name: String,
        @JvmField var type: String,
        @JvmField var parameters: HashMap<String, String>
    ) : RcOpParam

    private class SyncRcOpParam(@JvmField var srcFs: String, @JvmField var dstFs: String) : RcOpParam {
        @JvmField var _async: Boolean = true
    }

    private class CopyRcOpParam(@JvmField var srcFs: String, @JvmField var dstFs: String) : RcOpParam {
        @JvmField var _async: Boolean = true
    }

    private class CopyFileRcOpParam(
        @JvmField var srcRemote: String,
        @JvmField var srcFs: String,
        @JvmField var dstRemote: String,
        @JvmField var dstFs: String
    ) : RcOpParam {
        @JvmField var _async: Boolean = true
    }

    private class MoveRcOpParam(
        @JvmField var srcFs: String,
        @JvmField var dstFs: String,
        @JvmField var deleteEmptySrcDirs: Boolean
    ) : RcOpParam {
        @JvmField var _async: Boolean = true
    }

    private class MoveFileRcOpParam(
        @JvmField var srcFs: String,
        @JvmField var srcRemote: String,
        @JvmField var dstFs: String,
        @JvmField var dstRemote: String
    ) : RcOpParam {
        @JvmField var _async: Boolean = true
    }

    private class DeleteRcOpParam(@JvmField var fs: String) : RcOpParam
    private class DeleteFileRcOpParam(@JvmField var fs: String, @JvmField var remote: String) : RcOpParam {
        @JvmField var _async: Boolean = true
    }

    private class FsInfoRcOpParam(@JvmField var fs: String) : RcOpParam
    private class ListRcOpParam(@JvmField var fs: String, @JvmField var remote: String) : RcOpParam
    private class MkDirRcOpParam(@JvmField var fs: String, @JvmField var remote: String) : RcOpParam
    private class RmDirRcOpParam(@JvmField var fs: String, @JvmField var remote: String) : RcOpParam
    private class PurgeRcOpParam(@JvmField var fs: String, @JvmField var remote: String) : RcOpParam {
        @JvmField var _async: Boolean = true
    }

    private class RmDirsRcOpParam @JvmOverloads constructor(
        @JvmField var fs: String,
        @JvmField var remote: String,
        @JvmField var leaveRoot: Boolean = false
    ) : RcOpParam

    private class PublicLinkRcOpParam(@JvmField var fs: String, @JvmField var remote: String) : RcOpParam
    private class JobStatusRcOpParam(@JvmField var jobid: Int) : RcOpParam
    private class AboutRcOpParam(@JvmField var fs: String) : RcOpParam

    internal interface RcOpParam
    internal interface RcOpResponse

    fun interface JobStatusHandler {
        fun handleJobStatus(jobStatusResponse: JobStatusResponse)
    }

    open class RcdOpException : RuntimeException {
        private var errorResponse: ErrorResponse? = null

        constructor(error: ErrorResponse) : super("Error when executing ${error.operation}") {
            this.errorResponse = error
        }

        protected constructor() : super()

        open val error: String?
            get() = errorResponse?.error

        open val code: Int
            get() = errorResponse?.status ?: 0
    }

    class RcdIOException(private val exception: IOException) : RcdOpException() {
        override val error: String
            get() = "${exception.javaClass.simpleName}: ${exception.message}"
    }

    //
    // Operation Response DTOs (no-arg constructors + @JvmField for Jackson compatibility)
    //

    open class GenericResponse

    @JsonIgnoreProperties(ignoreUnknown = true)
    private class EmptyOkResponse : GenericResponse(), RcOpResponse

    @JsonIgnoreProperties(ignoreUnknown = true)
    class ErrorResponse : GenericResponse(), RcOpResponse {
        @JvmField
        @field:JsonProperty("error")
        var error: String? = null

        @JvmField
        @field:JsonProperty("path")
        var operation: String? = null

        @JvmField
        @field:JsonProperty("status")
        var status: Int = 0
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    class ListRemotesResponse : RcOpResponse {
        @JvmField var remotes: Array<String>? = null
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    class ConfigDumpRemote {
        @JvmField var type: String? = null
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    class AboutResponse : RcOpResponse {
        @JvmField var free: Long = 0L
        @JvmField var total: Long = 0L
        @JvmField var trashed: Long = 0L
        @JvmField var used: Long = 0L
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    class JobStatusResponse : RcOpResponse {
        @JvmField var id: Int = 0
        @JvmField var finished: Boolean = false
        @JvmField var success: Boolean = false

        @JvmField
        @field:JsonDeserialize(using = Rfc3339Deserializer::class)
        var startTime: Long = 0L

        @JvmField
        @field:JsonDeserialize(using = Rfc3339Deserializer::class)
        var endTime: Long = 0L

        @JvmField var error: String? = null
        @JvmField var output: Any? = null
        @JvmField var progress: String? = null
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    class JobListResponse : RcOpResponse {
        @JvmField var jobids: IntArray? = null
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private class JobIdResponse : RcOpResponse {
        @JvmField var jobid: Int = 0
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private class ListRcOpResponse : RcOpResponse {
        @JvmField var list: Array<ListItem>? = null
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    class ListItem {
        @JvmField
        @field:JsonProperty("Path")
        var path: String? = null

        @JvmField
        @field:JsonProperty("Name")
        var name: String? = null

        @JvmField
        @field:JsonProperty("MimeType")
        var mimeType: String? = null

        @JvmField
        @field:JsonProperty("Size")
        var size: Long = 0L

        @JvmField
        @field:JsonProperty("ModTime")
        @field:JsonDeserialize(using = Rfc3339Deserializer::class)
        var lastModified: Long = 0L

        @JvmField
        @field:JsonProperty("IsDir")
        var isDir: Boolean = false
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    class FsInfoRcOpResponse : RcOpResponse {
        @JsonIgnoreProperties(ignoreUnknown = true)
        class FsInfoFeatures {
            @JvmField @field:JsonProperty("About") var about: Boolean = false
            @JvmField @field:JsonProperty("Copy") var copy: Boolean = false
            @JvmField @field:JsonProperty("DirMove") var dirMove: Boolean = false
            @JvmField @field:JsonProperty("Move") var move: Boolean = false
            @JvmField @field:JsonProperty("PublicLink") var publicLink: Boolean = false
            @JvmField @field:JsonProperty("PutStream") var putStream: Boolean = false
            @JvmField @field:JsonProperty("WrapFs") var wrapFs: Boolean = false
        }

        @JvmField @field:JsonProperty("Features") var features: FsInfoFeatures? = null
        @JvmField @field:JsonProperty("Hashes") var hashes: Array<String>? = null
        @JvmField @field:JsonProperty("Name") var name: String? = null
        @JvmField @field:JsonProperty("Precision") var precision: Long = 0L
        @JvmField @field:JsonProperty("String") var inLogsAs: String? = null
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private class PublicLinkRcOpResponse : RcOpResponse {
        @JvmField var url: String? = null
    }

    companion object {
        private const val TAG = "RcloneRcd"
        private const val MAX_JOB_STATUS_RETRIES = 5
        private val JSON = "application/json".toMediaTypeOrNull()

        private const val RUNNING = 0
        private const val EXITED = -1
        private const val ERROR = 1

        private fun initPass(): String {
            val values = ByteArray(16)
            SecureRandom().nextBytes(values)
            return Base64.encodeToString(values, Base64.NO_WRAP or Base64.URL_SAFE)
        }

        private fun drainStream(stream: InputStream) {
            Thread {
                val buf = ByteArray(4096)
                try {
                    while (stream.read(buf) != -1) {
                    }
                } catch (ignored: IOException) {
                }
            }.apply {
                isDaemon = true
                start()
            }
        }

        private fun nextAvailablePort(): Int {
            try {
                ServerSocket().use { serverSocket ->
                    serverSocket.reuseAddress = true
                    serverSocket.bind(java.net.InetSocketAddress("127.0.0.1", 0), 1)
                    return serverSocket.localPort
                }
            } catch (e: IOException) {
                FLog.e(TAG, "nextAvailablePort: could not get port", e)
            }
            throw IllegalStateException("No port available")
        }
    }
}
