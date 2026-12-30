package ca.pkay.rcloneexplorer.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.Dialogs.Dialogs
import ca.pkay.rcloneexplorer.Dialogs.FilePropertiesDialog
import ca.pkay.rcloneexplorer.Dialogs.LinkDialog
import ca.pkay.rcloneexplorer.Dialogs.LoadingDialog
import ca.pkay.rcloneexplorer.Dialogs.OpenAsDialog
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.Services.StreamingService
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartActivity
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartActivityForResult
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartService
import ca.pkay.rcloneexplorer.workmanager.EphemeralTaskManager
import es.dmoral.toasty.Toasty
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

object RemoteFileActions {
    private const val TAG = "RemoteFileActions"

    const val STREAMING_INTENT_RESULT = 468
    const val OPEN_AS_DEFAULT = -1
    const val OPEN_AS_TEXT = 1
    const val OPEN_AS_IMAGE = 2
    const val STREAM_OPEN_AS_DEFAULT = -1
    const val STREAM_OPEN_AS_VIDEO = 0
    const val STREAM_OPEN_AS_AUDIO = 1

    private val streamHttpClient: OkHttpClient by lazy {
        SharedHttpClient.base.newBuilder()
            .proxy(java.net.Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    private fun generateCapabilityToken(): String {
        val bytes = ByteArray(16)
        java.security.SecureRandom().nextBytes(bytes)
        return android.util.Base64.encodeToString(
            bytes,
            android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE
        )
    }

    private val streamSessionCounter = AtomicLong(1L)

    fun isStreamable(mimeType: String?, isDir: Boolean): Boolean =
        !isDir && mimeType != null && (mimeType.startsWith("video/") || mimeType.startsWith("audio/"))

    fun buildRenameTargetPath(itemPath: String, newName: String): String? {
        val trimmed = newName.trim()
        if (
            trimmed.isEmpty() ||
            trimmed == "." ||
            trimmed == ".." ||
            trimmed.contains('/') ||
            trimmed.contains('\\') ||
            trimmed.contains('\u0000')
        ) {
            return null
        }
        val normalizedItemPath = itemPath.trimEnd('/')
        if (normalizedItemPath.isEmpty()) {
            return null
        }
        val slash = normalizedItemPath.lastIndexOf('/')
        return when {
            slash < 0 -> trimmed
            slash == 0 -> "/$trimmed"
            else -> "${normalizedItemPath.substring(0, slash)}/$trimmed"
        }
    }

    fun normalizeOpenTargetPath(remoteName: String, relativeParentPath: String): String {
        val cleaned = relativeParentPath.trim().trimEnd('/')
        return if (cleaned.isEmpty()) "//$remoteName" else cleaned
    }

    fun resolveParentPathForMove(remoteName: String, itemPath: String): String {
        val normalized = itemPath.trimEnd('/')
        val slash = normalized.lastIndexOf('/')
        return if (slash > 0) normalized.substring(0, slash) else "//$remoteName"
    }

    fun isDescendantPath(candidatePath: String, parentDirPath: String): Boolean {
        val normParent = parentDirPath.trimEnd('/')
        return normParent.isNotEmpty() && candidatePath.startsWith("$normParent/")
    }

    fun remapDescendantPath(candidatePath: String, oldDirPath: String, newDirPath: String): String? {
        val normOld = oldDirPath.trimEnd('/')
        val normNew = newDirPath.trimEnd('/')
        if (normOld.isEmpty() || !candidatePath.startsWith("$normOld/")) {
            return null
        }
        return normNew + candidatePath.substring(normOld.length)
    }

    fun shouldShowOpenAs(isDir: Boolean): Boolean = !isDir

    fun shouldShowSync(remote: RemoteItem, isDir: Boolean): Boolean =
        isDir && remote.hasSyncSupport()

    fun shouldShowLink(remote: RemoteItem): Boolean = remote.hasLinkSupport()

    @Suppress("DEPRECATION")
    fun shouldShowDownload(remote: RemoteItem): Boolean =
        !remote.isRemoteType(RemoteItem.LOCAL, RemoteItem.SAFW) && !remote.isPathAlias

    fun shouldShowOpenContainingFolder(
        showOpenContainingFolder: Boolean,
        isDir: Boolean,
        favoritesMode: Boolean = false
    ): Boolean = if (favoritesMode) true else showOpenContainingFolder && !isDir

    fun shouldShowWriteActions(favoritesMode: Boolean): Boolean = !favoritesMode

    fun allocatePort(port: Int, allocateFallback: Boolean): Int {
        try {
            ServerSocket().use { serverSocket ->
                serverSocket.reuseAddress = true
                serverSocket.bind(InetSocketAddress("127.0.0.1", port))
                return serverSocket.localPort
            }
        } catch (_: IOException) {
            if (allocateFallback) {
                return allocatePort(0, false)
            }
        }
        throw IllegalStateException("No port available")
    }

    fun stopStreaming(context: Context) {
        StreamingService.stopActiveProcess()
        context.stopService(Intent(context, StreamingService::class.java))
    }

    fun showFilePopupMenu(
        context: Context,
        anchor: View,
        remote: RemoteItem?,
        fileItem: FileItem?,
        showOpenContainingFolder: Boolean = false,
        isFavorite: Boolean? = null,
        favoritesMode: Boolean = false,
        remoteAvailable: Boolean = remote != null,
        isDir: Boolean = fileItem?.isDir ?: false,
        onAction: (Int) -> Boolean
    ) {
        val popupMenu = PopupMenu(context, anchor)
        popupMenu.menuInflater.inflate(R.menu.file_explorer_menu, popupMenu.menu)
        popupMenu.setOnMenuItemClickListener { menuItem -> onAction(menuItem.itemId) }
        val allowRemoteActions = remoteAvailable && remote != null && fileItem != null
        val allowWrites = allowRemoteActions && shouldShowWriteActions(favoritesMode)
        popupMenu.menu.findItem(R.id.action_file_properties)?.isVisible = allowRemoteActions
        popupMenu.menu.findItem(R.id.action_open_as)?.isVisible = allowRemoteActions && shouldShowOpenAs(isDir)
        popupMenu.menu.findItem(R.id.action_sync)?.isVisible =
            allowRemoteActions && shouldShowSync(remote, isDir)
        popupMenu.menu.findItem(R.id.action_link)?.isVisible =
            allowRemoteActions && shouldShowLink(remote)
        popupMenu.menu.findItem(R.id.action_download)?.isVisible =
            allowRemoteActions && shouldShowDownload(remote)
        popupMenu.menu.findItem(R.id.action_serve)?.isVisible = allowRemoteActions
        popupMenu.menu.findItem(R.id.action_move)?.isVisible = allowWrites
        popupMenu.menu.findItem(R.id.action_rename)?.isVisible = allowWrites
        popupMenu.menu.findItem(R.id.action_delete)?.isVisible = allowWrites
        popupMenu.menu.findItem(R.id.action_open_folder)?.apply {
            isVisible = allowRemoteActions && shouldShowOpenContainingFolder(showOpenContainingFolder, isDir, favoritesMode)
            setTitle(if (favoritesMode) R.string.go_to_location else R.string.global_search_open_folder)
        }
        popupMenu.menu.findItem(R.id.action_toggle_favorite)?.apply {
            if (isFavorite == null) {
                isVisible = false
            } else {
                isVisible = true
                setTitle(if (isFavorite) R.string.remove_from_favorites else R.string.add_to_favorites)
            }
        }
        popupMenu.show()
    }

    fun showOpenAsDialog(fragmentManager: FragmentManager, fileItem: FileItem) {
        if (!fragmentManager.isStateSaved) {
            OpenAsDialog()
                .setFileItem(fileItem)
                .show(fragmentManager, "open as")
        }
    }

    fun showFileProperties(
        fragmentManager: FragmentManager,
        remote: RemoteItem,
        fileItem: FileItem
    ) {
        val dialog = FilePropertiesDialog()
            .setFile(fileItem)
            .setRemote(remote)
        if (remote.isCrypt) {
            dialog.withHashCalculations(false)
        }
        if (!fragmentManager.isStateSaved) {
            dialog.show(fragmentManager, "file properties")
        }
    }

    fun showServeProtocolDialog(context: Context, remote: RemoteItem, fileItem: FileItem) {
        val serveOptions = context.resources.getStringArray(R.array.serve_options)
        AlertDialog.Builder(context)
            .setItems(serveOptions) { _, which ->
                val protocol = when (which) {
                    0 -> StreamingService.SERVE_HTTP
                    1 -> StreamingService.SERVE_WEBDAV
                    else -> return@setItems
                }
                val allocatedPort = try {
                    allocatePort(0, false)
                } catch (_: IllegalStateException) {
                    Toasty.error(context, context.getString(R.string.streaming_task_failed), Toast.LENGTH_LONG, true).show()
                    return@setItems
                }
                val baseUrlToken = "/${generateCapabilityToken()}"
                val intent = Intent(context, StreamingService::class.java).apply {
                    putExtra(StreamingService.SERVE_PATH_ARG, fileItem.path)
                    putExtra(StreamingService.REMOTE_ARG, remote)
                    putExtra(StreamingService.SERVE_PROTOCOL, protocol)
                    putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, true)
                    putExtra(StreamingService.EXTRA_OPTIMIZE_STREAMING, protocol == StreamingService.SERVE_HTTP)
                    putExtra(StreamingService.EXTRA_BASE_URL, baseUrlToken)
                    putExtra(StreamingService.SERVE_PORT, allocatedPort)
                }
                // GH-87: Release old server
                stopStreaming(context)
                if (!tryStartService(context, intent)) {
                    Toasty.error(context, context.getString(R.string.streaming_task_failed), Toast.LENGTH_LONG, true).show()
                }
            }
            .setTitle(R.string.pick_a_protocol)
            .show()
    }

    fun showSyncDirectionDialog(context: Context, onDirectionSelected: (Int) -> Unit) {
        val options = context.resources.getStringArray(R.array.sync_direction_options)
        AlertDialog.Builder(context)
            .setTitle(R.string.select_sync_direction)
            .setItems(options) { _, which ->
                val direction = when (which + 1) {
                    SyncDirectionObject.SYNC_REMOTE_TO_LOCAL -> SyncDirectionObject.SYNC_REMOTE_TO_LOCAL
                    SyncDirectionObject.COPY_LOCAL_TO_REMOTE -> SyncDirectionObject.COPY_LOCAL_TO_REMOTE
                    SyncDirectionObject.COPY_REMOTE_TO_LOCAL -> SyncDirectionObject.COPY_REMOTE_TO_LOCAL
                    else -> SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
                }
                onDirectionSelected(direction)
            }
            .show()
    }

    fun showDeleteConfirmDialog(
        context: Context,
        remote: RemoteItem,
        deleteList: List<FileItem>,
        currentPath: String,
        onConfirmed: () -> Unit = {}
    ) {
        if (deleteList.isEmpty()) return
        val title = context.resources.getQuantityString(
            R.plurals.delete_x_items,
            deleteList.size,
            deleteList.size
        )
        val builder = AlertDialog.Builder(context)
            .setTitle(title)
            .setNegativeButton(context.getString(R.string.cancel), null)
            .setPositiveButton(context.getString(R.string.delete)) { _, _ ->
                for (deleteItem in deleteList) {
                    EphemeralTaskManager.queueDelete(context, remote, deleteItem, currentPath)
                }
                Toasty.info(context, context.getString(R.string.deleting_info), Toast.LENGTH_SHORT, true).show()
                onConfirmed()
            }
        if (deleteList.size == 1) {
            builder.setMessage(context.getString(R.string.name_will_be_deleted, deleteList[0].name))
        }
        builder.create().show()
    }

    fun downloadAndOpen(
        hostContextProvider: () -> Context?,
        appContext: Context,
        fragmentManager: FragmentManager,
        lifecycle: Lifecycle,
        isActive: () -> Boolean,
        executor: ExecutorService,
        mainHandler: Handler,
        remote: RemoteItem,
        fileItem: FileItem,
        openAs: Int
    ) {
        if (executor.isShutdown) return
        val cancelled = AtomicBoolean(false)
        val processRef = AtomicReference<Process?>(null)

        val uiCtx = hostContextProvider() ?: appContext
        val loadingDialog = LoadingDialog()
            .setCanCancel(false)
            .setTitle(uiCtx.getString(R.string.loading_file))
            .setNegativeButton(uiCtx.getString(R.string.cancel))
            .setOnNegativeListener(object : LoadingDialog.OnNegative {
                override fun onNegative() {
                    cancelled.set(true)
                    processRef.get()?.destroy()
                }
            })

        if (isActive() && !fragmentManager.isStateSaved) {
            loadingDialog.show(fragmentManager, "loading dialog")
        }

        executor.execute {
            val rc = Rclone(appContext)
            val mimeType = fileItem.mimeType
            val viewerBaseDir = File(appContext.cacheDir, "viewer")
            val requestDir = File(viewerBaseDir, java.util.UUID.randomUUID().toString())
            if (!requestDir.mkdirs()) {
                mainHandler.post {
                    Dialogs.dismissSilently(loadingDialog)
                    val activeCtx = hostContextProvider()
                    if (activeCtx != null && isActive()) {
                        Toasty.error(activeCtx, activeCtx.getString(R.string.worker_download_failed), Toast.LENGTH_LONG, true).show()
                    }
                }
                return@execute
            }
            val safeName = fileItem.name.replace('/', '_').replace('\\', '_').ifBlank { "download" }
            val fileLocationFile = File(requestDir, safeName)
            try {
                val baseCanonical = requestDir.canonicalPath + File.separator
                if (!fileLocationFile.canonicalPath.startsWith(baseCanonical)) {
                    requestDir.deleteRecursively()
                    mainHandler.post {
                        Dialogs.dismissSilently(loadingDialog)
                        val activeCtx = hostContextProvider()
                        if (activeCtx != null && isActive()) {
                            Toasty.error(activeCtx, activeCtx.getString(R.string.error_invalid_name), Toast.LENGTH_SHORT, true).show()
                        }
                    }
                    return@execute
                }
            } catch (_: IOException) {
                requestDir.deleteRecursively()
                mainHandler.post { Dialogs.dismissSilently(loadingDialog) }
                return@execute
            }
            val fileLocation = fileLocationFile.absolutePath

            val p = rc.downloadToFile(remote, fileItem, fileLocationFile)
            processRef.set(p)
            if (cancelled.get()) {
                p?.destroy()
                requestDir.deleteRecursively()
                mainHandler.post { Dialogs.dismissSilently(loadingDialog) }
                return@execute
            }
            val success = if (p != null) {
                // Drain stdout & stderr concurrently so rclone --stats JSON output never deadlocks waitFor().
                val outDrainer = Thread({
                    try {
                        p.inputStream.use { s ->
                            val buf = ByteArray(8192)
                            while (s.read(buf) != -1) {
                            }
                        }
                    } catch (_: IOException) {
                    }
                }, "rclone-dl-out").apply { isDaemon = true; start() }
                val errDrainer = Thread({
                    try {
                        // logErrorOutput() now always drains stderr to EOF (and logs if enabled).
                        rc.logErrorOutput(p)
                    } catch (_: IOException) {
                    }
                }, "rclone-dl-err").apply { isDaemon = true; start() }
                try {
                    p.waitFor()
                    outDrainer.join(500)
                    errDrainer.join(500)
                    val exit = p.exitValue()
                    exit == 0 && !cancelled.get()
                } catch (e: InterruptedException) {
                    p.destroy()
                    try {
                        outDrainer.join(300)
                        errDrainer.join(300)
                    } catch (_: InterruptedException) {
                    }
                    Thread.currentThread().interrupt()
                    if (!cancelled.get()) {
                        FLog.e(TAG, "DownloadAndOpen: error waiting for process", e)
                    }
                    false
                }
            } else {
                false
            }

            mainHandler.post {
                Dialogs.dismissSilently(loadingDialog)
                if (cancelled.get()) {
                    requestDir.deleteRecursively()
                    return@post
                }
                val activeCtx = hostContextProvider()
                if (!success) {
                    requestDir.deleteRecursively()
                    if (activeCtx != null && isActive()) {
                        Toasty.error(
                            activeCtx,
                            activeCtx.getString(R.string.worker_download_failed),
                            Toast.LENGTH_LONG,
                            true
                        ).show()
                    }
                    return@post
                }
                if (activeCtx == null) {
                    FLog.e(TAG, "Cannot provide file %s using dead context", fileLocation)
                    requestDir.deleteRecursively()
                    return@post
                }
                if (!isActive() || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
                    VaultManager.isLocked(activeCtx)
                ) {
                    requestDir.deleteRecursively()
                    return@post
                }
                val resolvedFile = File(fileLocation)
                val baseCanonicalOk = try {
                    resolvedFile.canonicalPath.startsWith(requestDir.canonicalPath + File.separator)
                } catch (_: IOException) {
                    false
                }
                if (!baseCanonicalOk) {
                    requestDir.deleteRecursively()
                    return@post
                }
                val sharedFileUri = try {
                    FileProvider.getUriForFile(
                        activeCtx,
                        "${BuildConfig.APPLICATION_ID}.fileprovider",
                        resolvedFile
                    )
                } catch (e: IllegalArgumentException) {
                    requestDir.deleteRecursively()
                    FLog.e(TAG, "FileProvider failed for %s", e, fileLocation)
                    Toasty.error(
                        activeCtx,
                        activeCtx.getString(R.string.worker_download_failed),
                        Toast.LENGTH_SHORT,
                        true
                    ).show()
                    return@post
                }
                val intent = Intent(Intent.ACTION_VIEW, sharedFileUri)
                when (openAs) {
                    OPEN_AS_TEXT -> intent.setDataAndType(sharedFileUri, "text/*")
                    OPEN_AS_IMAGE -> intent.setDataAndType(sharedFileUri, "image/*")
                    else -> if (!mimeType.isNullOrEmpty() && mimeType != "application/octet-stream") {
                        intent.setDataAndTypeAndNormalize(sharedFileUri, mimeType)
                    } else {
                        intent.setDataAndType(sharedFileUri, "*/*")
                    }
                }
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                tryStartActivity(activeCtx, intent)
            }
        }
    }

    fun streamFile(
        hostActivityProvider: () -> FragmentActivity?,
        hostContextProvider: () -> Context?,
        appContext: Context,
        fragmentManager: FragmentManager,
        lifecycle: Lifecycle,
        isActive: () -> Boolean,
        executor: ExecutorService,
        mainHandler: Handler,
        remote: RemoteItem,
        fileItem: FileItem,
        openAs: Int
    ) {
        if (executor.isShutdown) return
        val cancelled = AtomicBoolean(false)
        val activeCallRef = AtomicReference<Call?>(null)
        val uiCtx = hostContextProvider() ?: appContext
        val loadingDialog = LoadingDialog()
            .setCanCancel(false)
            .setTitle(R.string.loading)
            .setNegativeButton(uiCtx.getString(R.string.cancel))
            .setOnNegativeListener(object : LoadingDialog.OnNegative {
                override fun onNegative() {
                    cancelled.set(true)
                    activeCallRef.get()?.cancel()
                    stopStreaming(appContext)
                }
            })

        if (isActive() && !fragmentManager.isStateSaved) {
            loadingDialog.show(fragmentManager, "loading dialog")
        }

        executor.execute {
            val sessionId = streamSessionCounter.getAndIncrement()
            val port = try {
                allocatePort(0, false)
            } catch (e: IllegalStateException) {
                FLog.e(TAG, "StreamTask: no port available", e)
                mainHandler.post {
                    Dialogs.dismissSilently(loadingDialog)
                    val activeCtx = hostContextProvider()
                    if (activeCtx != null && isActive()) {
                        Toasty.error(
                            activeCtx,
                            activeCtx.getString(R.string.streaming_task_failed),
                            Toast.LENGTH_LONG,
                            true
                        ).show()
                    }
                }
                return@execute
            }

            val streamToken = generateCapabilityToken()
            val serveIntent = Intent(appContext, StreamingService::class.java).apply {
                putExtra(StreamingService.SERVE_PATH_ARG, fileItem.path)
                putExtra(StreamingService.REMOTE_ARG, remote)
                putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, false)
                putExtra(StreamingService.EXTRA_OPTIMIZE_STREAMING, true)
                putExtra(StreamingService.EXTRA_SESSION_ID, sessionId)
                putExtra(StreamingService.EXTRA_BASE_URL, "/$streamToken")
                putExtra(StreamingService.SERVE_PORT, port)
            }
            // GH-87: Release old stream immediately
            stopStreaming(appContext)
            if (cancelled.get()) {
                mainHandler.post { Dialogs.dismissSilently(loadingDialog) }
                return@execute
            }
            if (!tryStartService(appContext, serveIntent)) {
                mainHandler.post {
                    Dialogs.dismissSilently(loadingDialog)
                    val activeCtx = hostContextProvider()
                    if (activeCtx != null && isActive()) {
                        Toasty.error(
                            activeCtx,
                            activeCtx.getString(R.string.streaming_task_failed),
                            Toast.LENGTH_LONG,
                            true
                        ).show()
                    }
                }
                return@execute
            }
            if (cancelled.get()) {
                StreamingService.markSessionCancelled(sessionId)
                stopStreaming(appContext)
                mainHandler.post { Dialogs.dismissSilently(loadingDialog) }
                return@execute
            }

            val uri = Uri.parse("http://127.0.0.1:$port")
                .buildUpon()
                .appendPath(streamToken)
                .appendPath(fileItem.name)
                .build()

            val intent = Intent(Intent.ACTION_VIEW)
            when (openAs) {
                STREAM_OPEN_AS_VIDEO -> intent.setDataAndType(uri, "video/*")
                STREAM_OPEN_AS_AUDIO -> intent.setDataAndType(uri, "audio/*")
                else -> {
                    val type = fileItem.mimeType
                    when {
                        type != null && type.startsWith("audio/") -> intent.setDataAndType(uri, "audio/*")
                        type != null && type.startsWith("video/") -> intent.setDataAndType(uri, "video/*")
                        else -> intent.data = uri
                    }
                }
            }

            val request = Request.Builder().url(uri.toString()).head().build()
            var waitTime = 30L * 1000L
            var available = false
            var serveError: String? = null

            while (waitTime > 0 && !cancelled.get() && isActive() && !Thread.currentThread().isInterrupted) {
                StreamingService.getFailureForSession(sessionId)?.let { err ->
                    serveError = err
                    break
                }
                val waitStart = System.nanoTime()
                try {
                    FLog.v(TAG, "StreamTask: HEAD %s", uri.toString())
                    val call = streamHttpClient.newCall(request)
                    activeCallRef.set(call)
                    if (cancelled.get()) {
                        call.cancel()
                        break
                    }
                    call.execute().use { response ->
                        if (BuildConfig.DEBUG) {
                            val headerFields = response.headers.toMultimap()
                            val headers = headerFields.entries.joinToString(",", "{", "}") { (k, v) -> "$k=$v" }
                            FLog.v(TAG, "StreamTask: Response %s", headers)
                        }
                        if (response.isSuccessful) {
                            available = true
                        } else if (response.code in 300..399 || response.code in 400..499) {
                            serveError = "HTTP ${response.code}"
                        }
                    }
                } catch (_: IOException) {
                    FLog.v(TAG, "StreamTask: Server not (yet) online")
                } finally {
                    activeCallRef.set(null)
                }

                if (available || cancelled.get() || !isActive()) {
                    break
                }
                StreamingService.getFailureForSession(sessionId)?.let { err ->
                    serveError = err
                }
                if (serveError != null) break
                try {
                    Thread.sleep(150)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
                val waitEnd = System.nanoTime()
                waitTime -= (waitEnd - waitStart) / 1_000_000L
            }

            mainHandler.post {
                Dialogs.dismissSilently(loadingDialog)
                if (cancelled.get()) {
                    stopStreaming(appContext)
                    return@post
                }
                val activeCtx = hostContextProvider()
                val act = hostActivityProvider()
                if (!isActive() || activeCtx == null || act == null ||
                    !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
                    VaultManager.isLocked(activeCtx)
                ) {
                    FLog.w(TAG, "Streaming failed: user navigated away or vault locked before stream could load")
                    stopStreaming(appContext)
                    return@post
                }
                if (available) {
                    tryStartActivityForResult(act, intent, STREAMING_INTENT_RESULT)
                } else {
                    val baseMsg = activeCtx.getString(R.string.streaming_task_failed)
                    val msg = if (!serveError.isNullOrBlank()) "$baseMsg\n$serveError" else baseMsg
                    Toasty.error(activeCtx, msg, Toast.LENGTH_LONG, true).show()
                    stopStreaming(appContext)
                }
            }
        }
    }

    fun generateAndShowLink(
        contextProvider: () -> Context?,
        appContext: Context,
        fragmentManager: FragmentManager,
        lifecycle: Lifecycle,
        isActive: () -> Boolean,
        executor: ExecutorService,
        mainHandler: Handler,
        remote: RemoteItem,
        linkPath: String
    ) {
        if (executor.isShutdown) return
        val loadingDialog = LoadingDialog().setTitle(R.string.generating_public_link)
        if (isActive() && !fragmentManager.isStateSaved) {
            loadingDialog.show(fragmentManager, "loading dialog")
        }

        executor.execute {
            val link = Rclone(appContext).link(remote, linkPath)
            mainHandler.post {
                Dialogs.dismissSilently(loadingDialog)
                val ctx = contextProvider() ?: return@post

                if (link == null) {
                    if (isActive()) {
                        Toasty.error(ctx, ctx.getString(R.string.error_generating_link), Toast.LENGTH_SHORT, true).show()
                    }
                    return@post
                }

                if (!isActive() || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
                    VaultManager.isLocked(ctx)
                ) {
                    return@post
                }

                if (!fragmentManager.isStateSaved) {
                    LinkDialog().setLinkUrl(link).show(fragmentManager, "link dialog")
                }

                val clipboardManager = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return@post
                val clip = ClipData.newPlainText("Copied link", link)
                ca.pkay.rcloneexplorer.security.SecurityUtils.markClipSensitive(clip)
                clipboardManager.setPrimaryClip(clip)
                Toasty.info(ctx, ctx.getString(R.string.link_copied_to_clipboard), Toast.LENGTH_SHORT, true).show()
            }
        }
    }
}
