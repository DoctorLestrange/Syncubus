package ca.pkay.rcloneexplorer

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME
import android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED
import android.provider.DocumentsContract.Document.COLUMN_SIZE
import android.provider.DocumentsContract.Document.MIME_TYPE_DIR
import android.provider.DocumentsContract.Root
import android.system.ErrnoException
import android.system.OsConstants
import android.util.LruCache
import androidx.annotation.IntDef
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import ca.pkay.rcloneexplorer.Services.RcdService
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.FLog
import io.github.x0b.safdav.provider.SingleRootProvider
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class VirtualContentProvider : SingleRootProvider(ROOT_ID, ROOT_DOC_ID) {

    @Volatile
    private var remotes: ConcurrentHashMap<String, RemoteItem>? = null

    @Volatile
    internal var asyncExc: Executor? = null

    @Volatile
    private var configModifiedTimestamp: Long = 0L
    @Volatile
    private var configFileLength: Long = -1L
    @Volatile
    private var configCacheGen: Long = -1L

    private val rcdWaitLock = Object()
    private val rcdConnectLock = Any()
    @Volatile
    private var connectComplete: Boolean = false

    private lateinit var remoteState: FsState
    private lateinit var rclone: Rclone
    private lateinit var preferences: SharedPreferences
    private lateinit var configFile: File

    @Volatile
    internal var rcd: RcloneRcd? = null

    @Volatile
    internal var rcdService: RcdService? = null

    @Volatile
    internal var rcdAvailable: Boolean = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            FLog.d(TAG, "onServiceConnected: service connected")
            val binder = service as RcdService.RcdBinder
            val svc = binder.service
            rcdService = svc
            synchronized(rcdWaitLock) {
                connectComplete = true
                rcdWaitLock.notifyAll()
            }
            asyncExc?.execute {
                try {
                    val localRcd = svc.getLocalRcd()
                    val online = localRcd != null && svc.waitOnline(3000L)
                    rcd = if (online) localRcd else null
                    rcdAvailable = online
                } catch (e: RuntimeException) {
                    FLog.e(TAG, "onServiceConnected: failed starting rcd", e)
                    rcdAvailable = false
                }
                reloadRemotesIfRequired()
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            FLog.d(TAG, "onServiceDisconnected: service disconnected")
            rcdAvailable = false
            synchronized(rcdWaitLock) {
                connectComplete = true
                rcdWaitLock.notifyAll()
            }
        }
    }

    private fun acquireRcd(): Boolean = synchronized(rcdConnectLock) {
        val ctx = context ?: return false
        if (VaultManager.isLocked(ctx)) return false
        if (!preferences.getBoolean(ctx.getString(R.string.pref_key_enable_vcp), false)) return false
        if (rcdAvailable && rcd?.isAlive == true) return true

        val existingSvc = rcdService
        if (existingSvc != null && !existingSvc.isShutdown) {
            val refreshed = try {
                existingSvc.getLocalRcd()
            } catch (e: RuntimeException) {
                FLog.e(TAG, "acquireRcd: failed starting local rcd", e)
                null
            }
            if (refreshed != null && refreshed.isAlive && existingSvc.waitOnline(3000L)) {
                rcd = refreshed
                rcdAvailable = true
                return true
            }
        }

        FLog.d(TAG, "acquireRcdService: connecting to RcdService")
        val appCtx = ctx.applicationContext
        if (rcdService?.isShutdown == true) {
            FLog.d(TAG, "Removing old binding")
            try {
                appCtx.unbindService(connection)
            } catch (ignored: IllegalArgumentException) {
            }
            rcdService = null
            rcd = null
            rcdAvailable = false
        }
        synchronized(rcdWaitLock) {
            connectComplete = false
        }
        startBindService(ctx)
        awaitRcdService()
        val boundSvc = rcdService
        if (boundSvc != null && !boundSvc.isShutdown && (rcd == null || rcd?.isAlive != true)) {
            val started = try {
                boundSvc.getLocalRcd()
            } catch (e: RuntimeException) {
                FLog.e(TAG, "acquireRcd: failed starting rcd after bind", e)
                null
            }
            rcd = started
            rcdAvailable = (started != null && started.isAlive && boundSvc.waitOnline(3000L))
        }
        if (rcdService == null || rcd == null || !rcdAvailable) {
            FLog.w(TAG, "acquireRcd: rcd not ready in time")
            return false
        }
        return true
    }

    private fun startBindService(ctx: Context) {
        val appCtx = ctx.applicationContext
        val startIntent = Intent(ctx, RcdService::class.java)
        appCtx.bindService(startIntent, connection, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appCtx.startForegroundService(startIntent)
            } else {
                appCtx.startService(startIntent)
            }
        } catch (e: IllegalStateException) {
            FLog.w(TAG, "startBindService: cannot start foreground service from background; relying on bindService", e)
        }
    }

    private fun awaitRcdService() {
        val deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(3000L)
        synchronized(rcdWaitLock) {
            while (!connectComplete) {
                val remainingNs = deadlineNs - System.nanoTime()
                if (remainingNs <= 0L) break
                val waitMs = (remainingNs / 1_000_000L).coerceAtLeast(1L)
                FLog.d(TAG, "acquireRcd: waiting for service")
                try {
                    rcdWaitLock.wait(waitMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }
    }

    private fun initAsyncPool() {
        asyncExc = Executors.newFixedThreadPool(4)
    }

    override fun attachInfo(context: Context, info: ProviderInfo) {
        super.attachInfo(context, info)
        rclone = Rclone(context)
        preferences = PreferenceManager.getDefaultSharedPreferences(context)
        configFile = File("${context.filesDir.path}/rclone.conf")
        remotes = ConcurrentHashMap()
        remoteState = FsState()
        initAsyncPool()
        asyncExc?.execute { reloadRemotesIfRequired() }
    }

    override fun onLowMemory() {
        remoteState.clearCache()
        if (remoteState.getStickies().isNotEmpty()) {
            FLog.w(TAG, "Device is running low on memory, losing changes if killed")
        }
    }

    override fun isChildDocument(parentDocumentId: String?, documentId: String): Boolean {
        if (parentDocumentId == null || !isSafeDocumentId(documentId) || !isSafeDocumentId(parentDocumentId)) return false
        val prefix = if (parentDocumentId.endsWith("/")) parentDocumentId else "$parentDocumentId/"
        return documentId == parentDocumentId ||
            documentId.startsWith(prefix) ||
            (parentDocumentId.endsWith(":") && documentId.startsWith(parentDocumentId))
    }

    @Throws(FileNotFoundException::class)
    override fun queryRecentDocuments(rootId: String, projection: Array<String>?): Cursor =
        super.queryRecentDocuments(rootId, projection)

    @Throws(FileNotFoundException::class)
    override fun createWebLinkIntent(documentId: String, options: Bundle?): IntentSender =
        super.createWebLinkIntent(documentId, options)

    override fun queryRoots(projection: Array<String>?): Cursor {
        FLog.v(TAG, "queryRoots: root document requested")
        val ctx = context!!
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)
        val vcpEnabled = sharedPreferences.getBoolean(ctx.getString(R.string.pref_key_enable_vcp), false)
        val pretendLocal = sharedPreferences.getBoolean(ctx.getString(R.string.pref_key_vcp_declare_local), true)
        var flags = Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD or Root.FLAG_SUPPORTS_SEARCH
        if (pretendLocal) {
            flags = flags or Root.FLAG_LOCAL_ONLY
        }
        val currentRemotes = remotes
        return when {
            !vcpEnabled || VaultManager.isLocked(ctx) -> {
                FLog.v(TAG, "queryRoots: VCP disabled or vault locked")
                MatrixCursor(VCP_ROOT_PROJECTION)
            }
            currentRemotes != null -> {
                FLog.v(TAG, "queryRoots: VCP ready")
                val oldRemotes = HashSet(currentRemotes.keys)
                asyncExc?.execute {
                    if (acquireRcd()) {
                        reloadRemotesIfRequired()
                    }
                    if (oldRemotes != currentRemotes.keys) {
                        FLog.v(TAG, "queryRoots: notify remote data change")
                        ctx.contentResolver.notifyChange(getRootUri(), null)
                    } else {
                        FLog.v(TAG, "queryRoots: no remote data change")
                    }
                }
                val size = currentRemotes.size
                val summary = ctx.resources.getQuantityString(R.plurals.virtual_content_provider_summary, size, size)
                buildRoot(R.mipmap.ic_launcher, R.string.app_name, summary, flags)
            }
            else -> {
                FLog.v(TAG, "queryRoots: VCP loading")
                asyncExc?.execute {
                    if (acquireRcd()) {
                        reloadRemotesIfRequired()
                    }
                    ctx.contentResolver.notifyChange(getRootUri(), null)
                }
                buildRoot(R.mipmap.ic_launcher, R.string.app_name, ctx.getString(R.string.loading), flags)
            }
        }
    }

    @SuppressLint("InlinedApi")
    private fun addRootDocProjectedRow(cursor: MatrixCursor) {
        val projection = cursor.columnNames
        val row = arrayOfNulls<Any>(projection.size)
        for (i in projection.indices) {
            row[i] = when (projection[i]) {
                Document.COLUMN_FLAGS ->
                    Document.FLAG_DIR_SUPPORTS_CREATE or Document.FLAG_SUPPORTS_DELETE or
                        Document.FLAG_SUPPORTS_COPY or Document.FLAG_SUPPORTS_MOVE or
                        Document.FLAG_SUPPORTS_RENAME or Document.FLAG_SUPPORTS_SETTINGS
                Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME -> ROOT_DOC_ID
                Document.COLUMN_MIME_TYPE -> MIME_TYPE_DIR
                else -> null
            }
        }
        cursor.addRow(row)
    }

    @Throws(FileNotFoundException::class)
    override fun queryDocument(documentId: String, projection: Array<String>?): Cursor {
        val ctx = context ?: throw FileNotFoundException()
        if (VaultManager.isLocked(ctx) || !preferences.getBoolean(ctx.getString(R.string.pref_key_enable_vcp), false)) {
            throw FileNotFoundException("Provider locked or disabled")
        }
        if (rcdAvailable) {
            rcdService?.onNotifyUse()
        }
        FLog.v(TAG, "queryDocument(): %s", documentId)
        if (!isSafeDocumentId(documentId)) throw FileNotFoundException("Invalid documentId")
        val cols = projection ?: DEFAULT_DOCUMENT_PROJECTION
        return when {
            ROOT_DOC_ID == documentId -> {
                grantPermission(documentId)
                MatrixCursor(cols).also { addRootDocProjectedRow(it) }
            }
            isRemoteDocument(documentId) -> {
                val remoteName = getRemoteName(getShortId(documentId))
                grantPermission(documentId)
                getRemotesAsCursor(cols, remoteName)
            }
            else -> {
                if (!isSafeDocumentId(documentId)) throw FileNotFoundException("Invalid documentId")
                val cached = getFileItem(getShortId(documentId))
                if (cached != null) {
                    grantPermission(documentId)
                    val resolvedMime = FileItem.getMimeType(cached.mimeType, cached.path)
                    val copy = RcloneRcd.ListItem().apply {
                        path = cached.path
                        name = cached.name
                        mimeType = resolvedMime
                        size = cached.size
                        lastModified = cached.lastModified
                        isDir = cached.isDir
                    }
                    FLog.v(TAG, "queryDocument(%s): %s, %s, %s, %d", documentId, copy.path, copy.mimeType, copy.name, copy.lastModified)
                    MatrixCursor(cols).apply {
                        addRow(getForProjection(copy, getRootedDocumentId(documentId), cols))
                    }
                } else {
                    val ctx = context!!
                    val bundle = Bundle().apply {
                        putString(DocumentsContract.EXTRA_ERROR, ctx.getString(R.string.virtual_content_provider_null_content))
                        putString(DocumentsContract.EXTRA_INFO, ctx.getString(R.string.virtual_content_provider_null_content))
                    }
                    ExtrasMatrixCursor(cols, bundle)
                }
            }
        }
    }

    private fun addFileItemRow(cursor: MatrixCursor, documentId: String, item: ListItem) {
        val rootedId = getRootedDocumentId(documentId)
        val projection = cursor.columnNames
        val row = arrayOfNulls<Any>(projection.size)
        for (i in projection.indices) {
            row[i] = when (projection[i]) {
                Document.COLUMN_DOCUMENT_ID -> rootedId
                Document.COLUMN_DISPLAY_NAME -> item.name
                Document.COLUMN_MIME_TYPE -> if (item.isDir) MIME_TYPE_DIR else item.mimeType
                Document.COLUMN_FLAGS -> getFlags(item)
                Document.COLUMN_SIZE -> item.size
                Document.COLUMN_LAST_MODIFIED -> item.lastModified
                else -> null
            }
        }
        cursor.addRow(row)
    }

    @Throws(FileNotFoundException::class)
    override fun querySearchDocuments(rootId: String, query: String, projection: Array<String>?): Cursor {
        val ctx = context ?: throw FileNotFoundException()
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        if (VaultManager.isLocked(ctx) || !preferences.getBoolean(ctx.getString(R.string.pref_key_enable_vcp), false)) {
            return cursor
        }
        val res = remoteState.search(query)
        for ((key, node) in res) {
            node.item?.let { addFileItemRow(cursor, key, it) }
        }
        return cursor
    }

    @Throws(FileNotFoundException::class)
    override fun queryChildDocuments(
        rawParentDocumentId: String,
        projection: Array<String>?,
        sortOrder: String?
    ): Cursor {
        FLog.v(TAG, "queryChildDocuments(): parent=%s", rawParentDocumentId)
        val ctx = context ?: throw FileNotFoundException("Context unavailable")
        if (VaultManager.isLocked(ctx) || !preferences.getBoolean(ctx.getString(R.string.pref_key_enable_vcp), false)) {
            throw FileNotFoundException("Provider locked or disabled")
        }
        if (sortOrder != null && sortOrder != "_display_name ASC") {
            FLog.w(TAG, "Specified sort order not supported, using default")
        }
        if (ROOT_DOC_ID == rawParentDocumentId) {
            return getRemotesAsCursor(projection ?: DEFAULT_REMOTE_PROJECTION, null)
        }
        if (rawParentDocumentId == ROOT_DOC_PREFIX || !rawParentDocumentId.startsWith(ROOT_DOC_PREFIX) || !isSafeDocumentId(rawParentDocumentId)) {
            throw FileNotFoundException("Invalid document id: $rawParentDocumentId")
        }
        val cols = projection ?: DEFAULT_DOCUMENT_PROJECTION
        val parentDocumentId = rawParentDocumentId.substring(ROOT_DOC_PREFIX.length)
        val remoteName = getRemoteName(getShortId(rawParentDocumentId))
        val remoteItem = getRemoteItem(remoteName)
        val idx = parentDocumentId.indexOf("/")
        var dirPath = if (idx != -1) parentDocumentId.substring(idx + 1) else ""

        @Suppress("DEPRECATION")
        if (RemoteItem.LOCAL == remoteItem.type && dirPath.isEmpty()) {
            dirPath = Rclone.getLocalRemotePathPrefix(remoteItem, context!!)
        }
        val result = MatrixCursor(cols)
        var directFiles: Array<ListItem>? = null
        var extraInfo: String? = "unknown error"
        val bundle = Bundle()
        try {
            if (acquireRcd()) {
                directFiles = rcd?.list(remoteItem.name, dirPath)
            } else {
                val contentResolver = context!!.contentResolver
                val targetUri = DocumentsContract.buildChildDocumentsUri(
                    BuildConfig.VCP_AUTHORITY,
                    getRootedDocumentId(getShortId(rawParentDocumentId))
                )
                result.setNotificationUri(contentResolver, targetUri)
                bundle.putBoolean(DocumentsContract.EXTRA_LOADING, true)
                asyncExc?.execute {
                    val ready = try {
                        acquireRcd()
                    } catch (_: Exception) {
                        false
                    }
                    if (!ready) {
                        try {
                            Thread.sleep(1000L)
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            return@execute
                        }
                    }
                    FLog.d(TAG, "queryChildDocuments: notifying %s (ready=%s)", targetUri, ready)
                    contentResolver.notifyChange(targetUri, null)
                }
                return ExtrasMatrixCursor(cols, bundle).apply {
                    setNotificationUri(contentResolver, targetUri)
                }
            }
        } catch (e: RcloneRcd.RcdOpException) {
            extraInfo = e.error
        }

        if (directFiles == null) {
            val ctx = context!!
            extraInfo = if (extraInfo == null) {
                ctx.getString(R.string.virtual_content_provider_null_content)
            } else {
                ctx.getString(R.string.virtual_content_provider_exception_error, extraInfo)
            }
            bundle.putString(DocumentsContract.EXTRA_ERROR, extraInfo)
            bundle.putString(DocumentsContract.EXTRA_INFO, ctx.getString(R.string.virtual_content_provider_exception_advice))
            return ExtrasMatrixCursor(cols, bundle)
        }
        directFiles.sortWith(decodeSorting(sortOrder))
        for (item in directFiles) {
            val shortId = "$remoteName:${getRelativeItemPath(item.path.orEmpty())}"
            remoteState.put(shortId, item, FsStateNode.CACHED)
            result.addRow(getForProjection(item, getRootedDocumentId(shortId), cols))
        }
        return result
    }

    private fun decodeSorting(rawSortOrder: String?): Comparator<ListItem> {
        val noOp = Comparator<ListItem> { _, _ -> 0 }
        if (rawSortOrder == null) return noOp
        val sortOrder = if (rawSortOrder.contains(",")) {
            rawSortOrder.substring(0, rawSortOrder.indexOf(",")).trim()
        } else {
            rawSortOrder
        }
        val lastSpace = sortOrder.lastIndexOf(' ')
        if (lastSpace <= 0) return noOp
        val column = sortOrder.substring(0, lastSpace)
        val dir = if (sortOrder.endsWith(" DESC")) -1 else 1
        return when (column) {
            COLUMN_DISPLAY_NAME -> Comparator { a, b ->
                val an = a.name.orEmpty()
                val bn = b.name.orEmpty()
                dir * an.compareTo(bn)
            }
            COLUMN_LAST_MODIFIED -> Comparator { a, b -> dir * a.lastModified.compareTo(b.lastModified) }
            COLUMN_SIZE -> Comparator { a, b -> dir * a.size.compareTo(b.size) }
            else -> noOp
        }
    }

    @SuppressLint("InlinedApi")
    private fun getFlags(item: ListItem): Int {
        val dirFlags = if (item.isDir) Document.FLAG_DIR_SUPPORTS_CREATE else Document.FLAG_SUPPORTS_WRITE
        return Document.FLAG_SUPPORTS_COPY or
            Document.FLAG_SUPPORTS_DELETE or
            Document.FLAG_SUPPORTS_MOVE or
            Document.FLAG_SUPPORTS_RENAME or
            dirFlags
    }

    @SuppressLint("InlinedApi")
    private fun getFlags(@Suppress("UNUSED_PARAMETER") item: RemoteItem): Int =
        Document.FLAG_SUPPORTS_COPY or
            Document.FLAG_SUPPORTS_DELETE or
            Document.FLAG_SUPPORTS_MOVE or
            Document.FLAG_SUPPORTS_WRITE or
            Document.FLAG_SUPPORTS_RENAME or
            Document.FLAG_DIR_SUPPORTS_CREATE

    private fun getForProjection(item: ListItem, path: String, columns: Array<String>): Array<Any?> {
        if (columns === DEFAULT_DOCUMENT_PROJECTION) {
            return arrayOf(path, item.name, if (item.isDir) MIME_TYPE_DIR else item.mimeType, getFlags(item), item.size, item.lastModified)
        }
        return Array(columns.size) { i ->
            when (columns[i]) {
                Document.COLUMN_DOCUMENT_ID -> path
                Document.COLUMN_DISPLAY_NAME -> item.name
                Document.COLUMN_FLAGS -> getFlags(item)
                Document.COLUMN_MIME_TYPE -> if (item.isDir) MIME_TYPE_DIR else item.mimeType
                Document.COLUMN_LAST_MODIFIED -> item.lastModified
                Document.COLUMN_SIZE -> item.size
                else -> null
            }
        }
    }

    @SuppressLint("InlinedApi")
    private fun getForProjection(item: RemoteItem, columns: Array<String>): Array<Any?> {
        val documentId = "$ROOT_DOC_ID/${item.name}:"
        if (columns === DEFAULT_DOCUMENT_PROJECTION) {
            return arrayOf(documentId, item.displayName, MIME_TYPE_DIR, getFlags(item), null, null)
        }
        val ctx = context!!
        val pref = PreferenceManager.getDefaultSharedPreferences(ctx)
        val renamedRemotes = pref.getStringSet(ctx.getString(R.string.pref_key_renamed_remotes), emptySet()).orEmpty()
        return Array(columns.size) { i ->
            when (columns[i]) {
                Document.COLUMN_DOCUMENT_ID -> documentId
                Document.COLUMN_DISPLAY_NAME -> {
                    if (renamedRemotes.contains(item.name)) {
                        pref.getString(ctx.getString(R.string.pref_key_renamed_remote_prefix, item.name), item.name)
                    } else {
                        item.name
                    }
                }
                Document.COLUMN_FLAGS -> Document.FLAG_SUPPORTS_SETTINGS or getFlags(item)
                Document.COLUMN_MIME_TYPE -> MIME_TYPE_DIR
                Document.COLUMN_ICON -> item.remoteIcon
                else -> null
            }
        }
    }

    @Throws(FileNotFoundException::class)
    override fun createDocument(parentDocumentId: String, mimeType: String, rawDisplayName: String): String {
        val ctx = context ?: throw FileNotFoundException()
        if (VaultManager.isLocked(ctx) || !preferences.getBoolean(ctx.getString(R.string.pref_key_enable_vcp), false)) {
            throw FileNotFoundException("Provider locked or disabled")
        }
        if (parentDocumentId == ROOT_DOC_ID || parentDocumentId == ROOT_DOC_PREFIX || !isSafeDocumentId(parentDocumentId)) {
            throw FileNotFoundException("Invalid parent documentId")
        }
        val displayName = ca.pkay.rcloneexplorer.security.SecurityUtils.stripControlAndBidiChars(rawDisplayName)
            .replace('/', '_').replace('\\', '_').replace(':', '_').replace('\u0000', '_').trim()
        if (displayName.isEmpty() || displayName == "." || displayName == "..") {
            throw IllegalArgumentException("Invalid display name")
        }
        var resolvedName = displayName
        var documentId = getTargetByChild(parentDocumentId, resolvedName)
        var existingItem = getFileItem(getNoRootId(documentId))
        var noConflictId = 2
        while (existingItem != null) {
            resolvedName = "$displayName (${noConflictId++})"
            documentId = getTargetByChild(parentDocumentId, resolvedName)
            existingItem = getFileItem(getNoRootId(documentId))
        }
        FLog.v(TAG, "createDocument: %s", documentId)

        val cacheId = getNoRootId(documentId)
        val rclonePath = getRclonePath(documentId)
        val item = ListItem().apply {
            path = rclonePath
            name = resolvedName
            lastModified = System.currentTimeMillis()
            this.mimeType = mimeType
            isDir = MIME_TYPE_DIR == mimeType
        }

        if (item.isDir) {
            try {
                val remoteName = getRemoteName(cacheId)
                if (acquireRcd()) {
                    val activeRcd = rcd ?: throw FileNotFoundException()
                    activeRcd.mkDir(remoteName, rclonePath)
                } else {
                    throw FileNotFoundException()
                }
            } catch (e: RcloneRcd.RcdOpException) {
                if (e !is RcloneRcd.RcdIOException) {
                    FLog.e(TAG, "Unexpected RCD error", e)
                }
                throw FileNotFoundException(e.error)
            }
        } else {
            remoteState.put(cacheId, item, FsStateNode.STICKY)
        }

        notifyChange(documentId)
        FLog.v(TAG, "createDocument: created %s, %s, %s, %s", documentId, mimeType, displayName, item.lastModified)
        return documentId
    }

    @Throws(FileNotFoundException::class)
    override fun renameDocument(documentId: String, displayName: String?): String {
        FLog.v(TAG, "renameDocument: %s -> %s", documentId, displayName)
        val ctx = context ?: throw FileNotFoundException()
        if (VaultManager.isLocked(ctx) || !preferences.getBoolean(ctx.getString(R.string.pref_key_enable_vcp), false)) {
            throw FileNotFoundException("Provider locked or disabled")
        }
        if (isRemoteDocument(documentId)) {
            FLog.e(TAG, "renameDocument: renaming remotes not (yet) supported")
            throw FileNotFoundException()
        }
        if (documentId == ROOT_DOC_ID || documentId == ROOT_DOC_PREFIX || !isSafeDocumentId(documentId)) {
            throw FileNotFoundException("Invalid documentId")
        }
        if (displayName.isNullOrEmpty() || displayName.contains(':') ||
            !ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeSingleName(displayName)
        ) {
            throw IllegalArgumentException("Invalid display name")
        }
        val remoteName = getRemoteName(getNoRootId(documentId))
        val srcPath = getRclonePath(documentId)
        val targetDocId = getTargetByChild(getParent(documentId), displayName)
        val dstPath = getRclonePath(targetDocId)
        if (!acquireRcd()) throw FileNotFoundException()
        val activeRcd = rcd ?: throw FileNotFoundException()

        val resultRef = java.util.concurrent.atomic.AtomicReference<RcloneRcd.JobStatusResponse?>()
        val latch = java.util.concurrent.CountDownLatch(1)
        val listener = object : RcloneRcd.DirectJobStatusHandler {
            override fun handleJobStatus(resp: RcloneRcd.JobStatusResponse) {
                FLog.v(TAG, "rename finished with: %s at %d", resp.success, resp.endTime)
                resultRef.set(resp)
                latch.countDown()
            }
        }
        val cacheId = getNoRootId(documentId)
        val isDir = getFileItem(cacheId)?.isDir == true
        return try {
            if (isDir) {
                activeRcd.move(getRcloneFullPath(cacheId), getRcloneFullPath(getNoRootId(targetDocId)), listener)
            } else {
                activeRcd.moveFile(remoteName, srcPath, remoteName, dstPath, listener)
            }
            val completed = try {
                latch.await(30_000, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw FileNotFoundException("Rename interrupted")
            }
            val resp = resultRef.get()
            if (!completed || resp == null || !resp.success) {
                FLog.w(TAG, "renameDocument: failed to rename %s to %s (completed=%s, err=%s)", srcPath, dstPath, completed, resp?.error)
                throw FileNotFoundException(resp?.error ?: "Rename failed or timed out")
            }
            if (isDir) remoteState.removeSubtree(cacheId) else remoteState.remove(cacheId)
            notifyChange(documentId)
            notifyChange(targetDocId)
            targetDocId
        } catch (e: RcloneRcd.RcdOpException) {
            FLog.e(TAG, "RCD move failure", e)
            throw FileNotFoundException(e.error)
        }
    }

    @Throws(FileNotFoundException::class)
    override fun deleteDocument(rawDocumentId: String) {
        FLog.v(TAG, "deleteDocument: %s", rawDocumentId)
        val ctx = context ?: throw FileNotFoundException()
        if (VaultManager.isLocked(ctx) || !preferences.getBoolean(ctx.getString(R.string.pref_key_enable_vcp), false)) {
            throw FileNotFoundException("Provider locked or disabled")
        }
        if (rawDocumentId == ROOT_DOC_ID || rawDocumentId == ROOT_DOC_PREFIX || !isSafeDocumentId(rawDocumentId)) {
            throw FileNotFoundException("Invalid documentId")
        }
        val noRoot = getNoRootId(rawDocumentId)
        val rootedDocumentId = if (noRoot.startsWith(ROOT_DOC_PREFIX)) noRoot else rawDocumentId
        if (isRemoteDocument(rootedDocumentId)) {
            FLog.e(TAG, "deleteDocument: deleting remotes not supported")
            throw UnsupportedOperationException()
        }
        val documentId = getNoRootId(rootedDocumentId)
        if (!isSafeDocumentId(documentId)) throw FileNotFoundException("Invalid documentId")
        val remoteName = getRemoteName(documentId)
        val document = getFileItem(documentId) ?: throw FileNotFoundException()

        if (!acquireRcd()) throw FileNotFoundException()
        val activeRcd = rcd ?: throw FileNotFoundException()

        val resultRef = java.util.concurrent.atomic.AtomicReference<RcloneRcd.JobStatusResponse?>()
        val latch = java.util.concurrent.CountDownLatch(1)
        val listener = object : RcloneRcd.DirectJobStatusHandler {
            override fun handleJobStatus(resp: RcloneRcd.JobStatusResponse) {
                FLog.v(TAG, "deleteDocument/onFinish(): success=%s", resp.success)
                resultRef.set(resp)
                latch.countDown()
            }
        }

        try {
            if (document.isDir) {
                activeRcd.purge(remoteName, document.path.orEmpty(), listener)
            } else {
                activeRcd.deleteFile(remoteName, document.path.orEmpty(), listener)
            }
            val completed = try {
                latch.await(30_000, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw FileNotFoundException("Delete interrupted")
            }
            val resp = resultRef.get()
            if (!completed || resp == null || !resp.success) {
                throw FileNotFoundException(resp?.error ?: "Delete failed or timed out")
            }
            if (document.isDir) remoteState.removeSubtree(documentId) else remoteState.remove(documentId)
            revokeDocumentPermission(rootedDocumentId)
            notifyChange(rootedDocumentId)
        } catch (e: RcloneRcd.RcdOpException) {
            FLog.e(TAG, "deleteDocument() failed", e)
            throw FileNotFoundException(e.error)
        }
    }

    @Throws(FileNotFoundException::class)
    override fun copyDocument(rootedSrcDocId: String, rootedTargetParentDocId: String): String {
        FLog.v(TAG, "copyDocument: %s -> %s", rootedSrcDocId, rootedTargetParentDocId)
        val ctx = context ?: throw FileNotFoundException()
        if (VaultManager.isLocked(ctx) || !preferences.getBoolean(ctx.getString(R.string.pref_key_enable_vcp), false)) {
            throw FileNotFoundException("Provider locked or disabled")
        }
        if (!isSafeDocumentId(rootedSrcDocId) || !isSafeDocumentId(rootedTargetParentDocId)) {
            throw FileNotFoundException("Invalid documentId")
        }
        if (isRemoteDocument(rootedSrcDocId)) {
            FLog.e(TAG, "copyDocument: copying remotes not supported")
            throw FileNotFoundException()
        }
        val sourceDocumentId = getNoRootId(rootedSrcDocId)
        val targetParentDocumentId = getNoRootId(rootedTargetParentDocId)
        if (!isSafeDocumentId(sourceDocumentId) || !isSafeDocumentId(targetParentDocumentId)) {
            throw FileNotFoundException("Invalid documentId")
        }
        val document = getFileItem(sourceDocumentId) ?: throw FileNotFoundException()
        val srcPath = getRcloneFullPath(sourceDocumentId)
        val srcRemoteName = getRemoteName(sourceDocumentId)
        val targetDocumentId = getTargetDocumentId(sourceDocumentId, targetParentDocumentId)
        val dstFullPath = getRcloneFullPath(targetDocumentId)
        val dstPath = getRclonePath(targetDocumentId)
        val dstRemoteName = getRemoteName(targetDocumentId)

        if (!acquireRcd()) throw FileNotFoundException()
        val activeRcd = rcd ?: throw FileNotFoundException()

        val resultRef = java.util.concurrent.atomic.AtomicReference<RcloneRcd.JobStatusResponse?>()
        val latch = java.util.concurrent.CountDownLatch(1)
        val listener = object : RcloneRcd.DirectJobStatusHandler {
            override fun handleJobStatus(resp: RcloneRcd.JobStatusResponse) {
                FLog.v(TAG, "copyDocument/onFinish(): success=%s", resp.success)
                resultRef.set(resp)
                latch.countDown()
            }
        }

        return try {
            if (document.isDir) {
                activeRcd.copy(srcPath, dstFullPath, listener)
            } else {
                activeRcd.copyFile(srcRemoteName, document.path.orEmpty(), dstRemoteName, dstPath, listener)
            }
            val completed = try {
                latch.await(30_000, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw FileNotFoundException("Copy interrupted")
            }
            val resp = resultRef.get()
            if (!completed || resp == null || !resp.success) {
                throw FileNotFoundException(resp?.error ?: "Copy failed or timed out")
            }
            notifyChange(targetDocumentId)
            getRootedDocumentId(targetDocumentId)
        } catch (e: RcloneRcd.RcdOpException) {
            FLog.e(TAG, "copyDocument() failed", e)
            throw FileNotFoundException(e.error)
        }
    }

    @Throws(FileNotFoundException::class)
    override fun moveDocument(
        rootedSrcDocId: String,
        sourceParentDocumentId: String,
        rootedTargetDocParentId: String
    ): String {
        FLog.d(TAG, "moveDocument: %s -> %s", rootedSrcDocId, rootedTargetDocParentId)
        val ctx = context ?: throw FileNotFoundException()
        if (VaultManager.isLocked(ctx) || !preferences.getBoolean(ctx.getString(R.string.pref_key_enable_vcp), false)) {
            throw FileNotFoundException("Provider locked or disabled")
        }
        if (!isSafeDocumentId(rootedSrcDocId) || !isSafeDocumentId(rootedTargetDocParentId)) {
            throw FileNotFoundException("Invalid documentId")
        }
        if (isRemoteDocument(rootedSrcDocId)) {
            FLog.e(TAG, "moveDocument: moving remotes not supported")
            throw FileNotFoundException()
        }
        val sourceDocumentId = getNoRootId(rootedSrcDocId)
        val targetParentDocumentId = getNoRootId(rootedTargetDocParentId)
        if (!isSafeDocumentId(sourceDocumentId) || !isSafeDocumentId(targetParentDocumentId)) {
            throw FileNotFoundException("Invalid documentId")
        }
        val document = getFileItem(sourceDocumentId) ?: throw FileNotFoundException()
        val targetDocumentId = getTargetDocumentId(sourceDocumentId, targetParentDocumentId)

        if (!acquireRcd()) throw FileNotFoundException()
        val activeRcd = rcd ?: throw FileNotFoundException()

        val resultRef = java.util.concurrent.atomic.AtomicReference<RcloneRcd.JobStatusResponse?>()
        val latch = java.util.concurrent.CountDownLatch(1)
        val listener = object : RcloneRcd.DirectJobStatusHandler {
            override fun handleJobStatus(resp: RcloneRcd.JobStatusResponse) {
                FLog.v(TAG, "move finished with: %s at %d", resp.success, resp.endTime)
                resultRef.set(resp)
                latch.countDown()
            }
        }

        return try {
            if (document.isDir) {
                activeRcd.move(getRcloneFullPath(sourceDocumentId), getRcloneFullPath(targetDocumentId), listener)
            } else {
                activeRcd.moveFile(
                    getRemoteName(sourceDocumentId),
                    getRclonePath(sourceDocumentId),
                    getRemoteName(targetDocumentId),
                    getRclonePath(targetDocumentId),
                    listener
                )
            }
            val completed = try {
                latch.await(30_000, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw FileNotFoundException("Move interrupted")
            }
            val resp = resultRef.get()
            if (!completed || resp == null || !resp.success) {
                throw FileNotFoundException(resp?.error ?: "Move failed or timed out")
            }
            if (document.isDir) remoteState.removeSubtree(sourceDocumentId) else remoteState.remove(sourceDocumentId)
            revokeDocumentPermission(rootedSrcDocId)
            notifyChange(rootedSrcDocId)
            notifyChange(targetDocumentId)
            getRootedDocumentId(targetDocumentId)
        } catch (e: RcloneRcd.RcdOpException) {
            FLog.e(TAG, "moveDocument() failed", e)
            throw FileNotFoundException(e.error)
        }
    }

    @Throws(FileNotFoundException::class)
    override fun removeDocument(documentId: String, parentDocumentId: String) {
        deleteDocument(documentId)
    }

    @Throws(FileNotFoundException::class)
    override fun getDocumentType(documentId: String): String {
        val ctx = context ?: throw FileNotFoundException()
        if (VaultManager.isLocked(ctx) || !preferences.getBoolean(ctx.getString(R.string.pref_key_enable_vcp), false)) {
            throw FileNotFoundException("Provider locked or disabled")
        }
        if (!isSafeDocumentId(documentId)) {
            throw FileNotFoundException("Invalid documentId")
        }
        val item = getFileItem(getNoRootId(documentId)) ?: throw FileNotFoundException()
        return FileItem.getMimeType(item.mimeType, item.path) ?: "application/octet-stream"
    }

    private fun notifyChange(documentId: String) {
        val ctx = context ?: return
        val documentUri = DocumentsContract.buildChildDocumentsUri(
            BuildConfig.VCP_AUTHORITY,
            getRootedDocumentId(documentId)
        )
        ctx.contentResolver.notifyChange(documentUri, null)
    }

    internal class DocumentIdException : RuntimeException()

    private fun getFileItem(rawDocumentId: String): ListItem? {
        val colon = rawDocumentId.indexOf(':')
        if (colon <= 0) return null
        var documentId = rawDocumentId.trimEnd('/')
        val sep = colon + 1
        if (documentId.length == sep) {
            FLog.w(TAG, "getFileItem: naked root! Your SAF client may be buggy.")
            documentId += '/'
        }
        if (documentId.substring(sep, sep + 1) != "/") {
            documentId = "${documentId.substring(0, sep)}/${documentId.substring(sep)}"
        }
        var cachedItem = remoteState.get(documentId).item
        if (cachedItem == null) {
            FLog.v(TAG, "getFileItem: refresh meta for %s", documentId)
            val remote = documentId.substring(0, colon)
            getRemoteItem(remote)
            val idx = documentId.indexOf("/", colon)
            val ldx = documentId.lastIndexOf("/")
            val dirPath = if (idx != -1 && ldx > idx) documentId.substring(idx + 1, ldx) else ""
            val name = documentId.substring(ldx + 1)
            if (!acquireRcd()) return null
            val items = try {
                rcd?.list(remote, dirPath) ?: return null
            } catch (e: RcloneRcd.RcdOpException) {
                return null
            }
            for (newItem in items) {
                val id = "$remote:/${newItem.path}"
                remoteState.put(id, newItem, FsStateNode.CACHED)
                if (newItem.name == name) {
                    cachedItem = newItem
                }
            }
        } else {
            FLog.v(TAG, "getFileItem: using cached for %s", documentId)
        }
        return cachedItem
    }

    private fun getRemotesAsCursor(projection: Array<String>, remoteName: String?): Cursor {
        val ctx = context!!
        if (!acquireRcd()) {
            val extras = Bundle(1).apply {
                putString(DocumentsContract.EXTRA_ERROR, ctx.getString(R.string.virtual_content_provider_service_error))
            }
            return ExtrasMatrixCursor(projection, extras)
        }
        return try {
            val cursor = MatrixCursor(projection)
            val notificationUri = if (remoteName != null) buildUriFromRemote(remoteName) else buildRemotesUri()
            cursor.setNotificationUri(ctx.contentResolver, notificationUri)
            asyncExc?.execute {
                if (reloadRemotesIfRequired()) {
                    ctx.contentResolver.notifyChange(notificationUri, null)
                }
            }
            val currentRemotes = remotes
            if (currentRemotes.isNullOrEmpty()) {
                val extras = Bundle(1).apply {
                    putString(DocumentsContract.EXTRA_INFO, ctx.getString(R.string.virtual_content_provider_no_remotes))
                }
                FLog.d(TAG, "getRemotesAsCursor: No remotes, returning empty cursor")
                return ExtrasMatrixCursor(projection, extras).apply {
                    setNotificationUri(ctx.contentResolver, notificationUri)
                }
            }
            for (item in currentRemotes.values) {
                if (remoteName != null) {
                    if (remoteName == item.name) {
                        cursor.addRow(getForProjection(item, projection))
                        break
                    }
                } else {
                    cursor.addRow(getForProjection(item, projection))
                }
            }
            FLog.d(TAG, "getRemotesAsCursor: Returning cursor with remotes")
            cursor
        } catch (e: RcloneRcd.RcdOpException) {
            val extras = Bundle(1).apply {
                putString(
                    DocumentsContract.EXTRA_ERROR,
                    ctx.getString(R.string.virtual_content_provider_exception_error, e.error)
                )
            }
            ExtrasMatrixCursor(projection, extras)
        }
    }

    @Throws(FileNotFoundException::class)
    override fun openDocument(
        rawDocumentId: String,
        mode: String,
        rawSignal: CancellationSignal?
    ): ParcelFileDescriptor {
        FLog.d(TAG, "openDocument: %s, mode=%s, package=%s", rawDocumentId, mode, callingPackage)
        val ctx = context ?: throw FileNotFoundException()
        if (VaultManager.isLocked(ctx) || !preferences.getBoolean(ctx.getString(R.string.pref_key_enable_vcp), false)) {
            throw FileNotFoundException("Provider locked or disabled")
        }
        if (ROOT_DOC_ID == rawDocumentId) throw FileNotFoundException()
        var documentId = getNoRootId(rawDocumentId)
        if (documentId.startsWith(ROOT_DOC_PREFIX)) {
            documentId = getNoRootId(documentId)
        }
        if (!isSafeDocumentId(documentId)) throw FileNotFoundException("Invalid documentId")
        val document = getFileItem(documentId)
        if (document == null || document.isDir) throw FileNotFoundException()
        val signal = rawSignal ?: CancellationSignal()
        if (signal.isCanceled) throw android.os.OperationCanceledException()
        val len = document.size
        val rcloneFullPath = getRcloneFullPath(documentId)
        when (mode) {
            "r" -> {
                val descriptors = try {
                    ParcelFileDescriptor.createReliablePipe()
                } catch (e: IOException) {
                    throw FileNotFoundException(e.message ?: "Failed to create pipe")
                }
                val consumer = descriptors[0]
                val producer = descriptors[1]
                var pipe: Rclone.DownloadPipeHandle? = null
                try {
                    pipe = rclone.downloadToPipeHandle(rcloneFullPath)
                    val activePipe = pipe
                    val thread = PipeTransferThread(
                        input = activePipe.inputStream,
                        output = ParcelFileDescriptor.AutoCloseOutputStream(producer),
                        cancellationSignal = signal,
                        streamLength = len,
                        errorProducer = producer,
                        onCancel = { activePipe.destroy() },
                        verifyProcessExit = {
                            val exit = activePipe.awaitExit()
                            if (exit != 0) activePipe.errorText().ifEmpty { "rclone cat failed (exit $exit)" } else null
                        }
                    )
                    signal.setOnCancelListener {
                        thread.interrupt()
                        activePipe.destroy()
                    }
                    if (signal.isCanceled) {
                        activePipe.destroy()
                        throw android.os.OperationCanceledException()
                    }
                    thread.start()
                    return consumer
                } catch (t: Throwable) {
                    pipe?.destroy()
                    try { consumer.close() } catch (_: IOException) {}
                    try { producer.close() } catch (_: IOException) {}
                    if (t is IOException) throw FileNotFoundException(t.message ?: "Failed opening remote stream")
                    throw t
                }
            }
            "w", "wt" -> {
                val descriptors = try {
                    ParcelFileDescriptor.createReliablePipe()
                } catch (e: IOException) {
                    throw FileNotFoundException(e.message ?: "Failed to create pipe")
                }
                val consumer = descriptors[0]
                val producer = descriptors[1]
                var pipe: Rclone.UploadPipeHandle? = null
                try {
                    pipe = rclone.uploadFromPipeHandle(rcloneFullPath)
                    val activePipe = pipe
                    val cancelAction = {
                        activePipe.destroy()
                        try { consumer.close() } catch (_: IOException) {}
                    }
                    val thread = PipeTransferThread(
                        input = ParcelFileDescriptor.AutoCloseInputStream(consumer),
                        output = activePipe.outputStream,
                        cancellationSignal = signal,
                        streamLength = len,
                        onCancel = cancelAction,
                        onFinish = {
                            val exit = activePipe.awaitExit()
                            if (exit == 0) {
                                // Clear sticky placeholder and cache so next lookup fetches real size/mtime.
                                remoteState.remove(documentId)
                                notifyChange(documentId)
                            } else {
                                if (remoteState.get(documentId).flags and FsStateNode.STICKY != 0) {
                                    remoteState.remove(documentId)
                                }
                                FLog.w(TAG, "openDocument upload failed (exit %d): %s", exit, activePipe.errorText())
                            }
                        }
                    )
                    signal.setOnCancelListener {
                        thread.interrupt()
                        cancelAction()
                    }
                    if (signal.isCanceled) {
                        cancelAction()
                        throw android.os.OperationCanceledException()
                    }
                    thread.start()
                    return producer
                } catch (t: Throwable) {
                    pipe?.destroy()
                    try { consumer.close() } catch (_: IOException) {}
                    try { producer.close() } catch (_: IOException) {}
                    if (t is IOException) throw FileNotFoundException(t.message ?: "Failed opening remote upload")
                    throw t
                }
            }
            else -> throw UnsupportedOperationException()
        }
    }

    private fun grantPermission(documentId: String) {
        val ctx = context ?: return
        if (!preferences.getBoolean(ctx.getString(R.string.pref_key_vcp_grant_all), false)) return
        val pkg = callingPackage ?: return
        val uri = DocumentsContract.buildDocumentUri(BuildConfig.VCP_AUTHORITY, documentId)
        // Never escalate a read-only grant to READ+WRITE: only propagate READ access when
        // the caller does not already hold write permission, and never grant write unprompted.
        val hasRead = ctx.checkCallingUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
        if (hasRead) return
        for (permission in ctx.contentResolver.outgoingPersistedUriPermissions) {
            if (permission.uri == uri) {
                FLog.v(TAG, "Client already has persisted permission, not granting additional permissions")
                return
            }
        }
        FLog.d(TAG, "granting read permission to client %s", pkg)
        ctx.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        activeInstance = java.lang.ref.WeakReference(this)
        val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
        if (prefs.getBoolean(ctx.getString(R.string.pref_key_enable_vcp), false) && !VaultManager.isLocked(ctx)) {
            FLog.d(TAG, "onCreate: initiating service connection")
            val appCtx = ctx.applicationContext
            appCtx.bindService(Intent(appCtx, RcdService::class.java), connection, Context.BIND_AUTO_CREATE)
        }
        return true
    }

    private fun getRemoteItem(name: String): RemoteItem {
        val map = remotes ?: throw IllegalArgumentException("Provider not initialized")
        var item = map[name]
        if (item == null) {
            reloadRemotesIfRequired()
            item = map[name] ?: throw IllegalArgumentException("Remote $name does not exist")
        }
        return item
    }

    @Synchronized
    internal fun reloadRemotesIfRequired(): Boolean {
        val map = remotes ?: return false
        synchronized(configFile) {
            val exists = configFile.exists()
            val lastModified = if (exists) configFile.lastModified() else 0L
            val length = if (exists) configFile.length() else -1L
            val cacheGen = Rclone.currentConfigCacheGeneration()
            if (!exists) {
                val hadEntries = map.isNotEmpty()
                configModifiedTimestamp = 0L
                configFileLength = -1L
                configCacheGen = cacheGen
                map.clear()
                return hadEntries
            }
            if (lastModified != configModifiedTimestamp || length != configFileLength || cacheGen != configCacheGen) {
                FLog.d(TAG, "reloadRemotesIfRequired(): requesting new remote config data")
                val ctx = context ?: return false
                if (VaultManager.isLocked(ctx)) {
                    map.clear()
                    return false
                }
                val fetched = rclone.getRemotesOrNull() ?: run {
                    FLog.w(TAG, "reloadRemotesIfRequired(): transient failure; retaining existing remotes")
                    return false
                }
                if (VaultManager.isLocked(ctx)) {
                    map.clear()
                    return false
                }
                val oldKeys = HashSet(map.keys)
                val newRemotes = HashSet<String>()
                for (remoteItem in fetched) {
                    @Suppress("DEPRECATION")
                    if (RemoteItem.SAFW == remoteItem.type || RemoteItem.LOCAL == remoteItem.type) {
                        continue
                    }
                    map[remoteItem.name] = remoteItem
                    newRemotes.add(remoteItem.name)
                }
                for (key in map.keys) {
                    if (!newRemotes.contains(key)) {
                        map.remove(key)
                    }
                }
                configModifiedTimestamp = lastModified
                configFileLength = length
                configCacheGen = cacheGen
                FLog.v(TAG, "reloadRemotesIfRequired(): remote config data updated")
                return oldKeys != newRemotes
            }
        }
        return false
    }

    private class FsCache(maxSize: Int) : LruCache<String, ListItem>(maxSize) {
        override fun sizeOf(key: String, value: ListItem): Int = 384
    }

    internal class FsState {
        private val stickyMap = ConcurrentHashMap<String, FsStateNode>()
        private val fsCache = FsCache(500 * 1024)

        fun put(noRootId: String, item: ListItem, flags: Int) {
            if (flags and FsStateNode.STICKY == 1) {
                FLog.v(TAG, "storing sticky: %s", noRootId)
                stickyMap[noRootId] = FsStateNode(item, flags)
            } else {
                FLog.v(TAG, "storing cached: %s", noRootId)
                stickyMap.remove(noRootId)
                fsCache.put(noRootId, item)
            }
        }

        fun get(noRootId: String): FsStateNode {
            FLog.v(TAG, "retrieving node: %s", noRootId)
            return stickyMap[noRootId] ?: FsStateNode(fsCache.get(noRootId), FsStateNode.CACHED)
        }

        fun remove(noRootId: String) {
            FLog.v(TAG, "removing node: %s", noRootId)
            stickyMap.remove(noRootId)
            fsCache.remove(noRootId)
        }

        fun removeSubtree(noRootDirId: String) {
            val trimmed = noRootDirId.trimEnd('/')
            val prefix = "$trimmed/"
            stickyMap.keys.removeAll { it == trimmed || it.startsWith(prefix) }
            for (key in fsCache.snapshot().keys) {
                if (key == trimmed || key.startsWith(prefix)) {
                    fsCache.remove(key)
                }
            }
        }

        fun search(searchTerm: String): Map<String, FsStateNode> {
            FLog.v(TAG, "searching: %s", searchTerm)
            val normalizedSearch = searchTerm.lowercase(Locale.ROOT).trim()
            val results = HashMap<String, FsStateNode>()
            val maxResults = 500
            for ((key, value) in stickyMap) {
                if (results.size >= maxResults) break
                val n = value.item?.name
                if (n != null && n.contains(normalizedSearch, ignoreCase = true)) {
                    results[key] = value
                }
            }
            if (results.size < maxResults) {
                for ((key, value) in fsCache.snapshot()) {
                    if (results.size >= maxResults) break
                    val n = value.name
                    if (n != null && n.contains(normalizedSearch, ignoreCase = true)) {
                        results[key] = FsStateNode(value, FsStateNode.CACHED)
                    }
                }
            }
            return results
        }

        fun getStickies(): Map<String, FsStateNode> = Collections.unmodifiableMap(stickyMap)

        fun clearCache() {
            fsCache.evictAll()
            stickyMap.clear()
        }
    }

    internal class FsStateNode(
        @JvmField var item: ListItem?,
        @JvmField var flags: Int = 0
    ) {
        @IntDef(value = [SOURCE_ITEM, DESTINATION_ITEM, STICKY, CACHED], flag = true)
        annotation class StateFlag

        companion object {
            const val STICKY = 1
            const val CACHED = 1 shl 1
            const val SOURCE_ITEM = 1 shl 2
            const val DESTINATION_ITEM = 1 shl 3
            const val LOCAL_WRITING = 1 shl 4
        }
    }

    private class PipeTransferThread @JvmOverloads constructor(
        private val input: InputStream,
        private val output: OutputStream,
        private val cancellationSignal: CancellationSignal,
        private val streamLength: Long,
        private val checkOverrun: Boolean = false,
        private val errorProducer: ParcelFileDescriptor? = null,
        private val onCancel: (() -> Unit)? = null,
        private val verifyProcessExit: (() -> String?)? = null,
        private val onFinish: (() -> Unit)? = null
    ) : Thread() {

        override fun run() {
            val buf = ByteArray(64 * 1024)
            var lengthBarrier = streamLength
            var failed = false
            var cancelNotified = false
            val notifyCancel = {
                if (!cancelNotified) {
                    cancelNotified = true
                    onCancel?.invoke()
                }
            }
            try {
                FLog.v(TAG, "Running Pipe Transfer...")
                var len = 0
                while (!isInterrupted && input.read(buf).also { len = it } > 0) {
                    lengthBarrier -= len
                    output.write(buf, 0, len)
                    if (checkOverrun && lengthBarrier < 0) {
                        FLog.d(TAG, "run: stopping transfer, end of stream")
                        break
                    }
                    if (cancellationSignal.isCanceled) {
                        FLog.d(TAG, "run: stopping transfer, cancelled")
                        notifyCancel()
                        break
                    }
                }
                FLog.v(TAG, "Stopping Pipe Transfer, cancelled=${cancellationSignal.isCanceled}")
                if (!cancellationSignal.isCanceled && !isInterrupted) {
                    output.flush()
                    val processErr = verifyProcessExit?.invoke()
                    if (processErr != null) {
                        failed = true
                        errorProducer?.let { pfd ->
                            try {
                                pfd.closeWithError(processErr)
                            } catch (_: IOException) {
                            }
                        }
                    }
                } else {
                    notifyCancel()
                }
            } catch (e: IOException) {
                failed = true
                notifyCancel()
                val cause = e.cause
                if (cause is ErrnoException && cause.errno == OsConstants.EPIPE) {
                    FLog.v(TAG, "Pipe closed unexpectedly, Pipe Transfer stopped")
                } else {
                    FLog.e(TAG, "PipeTransferThread, cancelled=%s", e, cancellationSignal.isCanceled)
                }
                errorProducer?.let { pfd ->
                    try {
                        pfd.closeWithError(e.message ?: "Pipe transfer failed")
                    } catch (_: IOException) {
                    }
                }
            } finally {
                try {
                    input.close()
                } catch (_: IOException) {
                }
                if (!failed || errorProducer == null) {
                    try {
                        output.close()
                    } catch (_: IOException) {
                    }
                }
                onFinish?.invoke()
            }
        }
    }

    private class ExtrasMatrixCursor(
        columnNames: Array<String>,
        private val extras: Bundle
    ) : MatrixCursor(columnNames) {
        override fun getExtras(): Bundle = extras
    }

    companion object {
        private val VCP_ROOT_PROJECTION = arrayOf(
            Root.COLUMN_ROOT_ID,
            Root.COLUMN_ICON,
            Root.COLUMN_TITLE,
            Root.COLUMN_FLAGS,
            Root.COLUMN_DOCUMENT_ID
        )

        private const val TAG = "VirtualContentProvider"
        private const val ROOT_ID = "rclone"

        @VisibleForTesting
        internal const val ROOT_DOC_ID = "$ROOT_ID/remotes"

        @VisibleForTesting
        internal const val ROOT_DOC_PREFIX = "$ROOT_DOC_ID/"

        @JvmStatic
        fun getRootUri(): Uri = DocumentsContract.buildRootsUri(BuildConfig.VCP_AUTHORITY)

        @Volatile
        private var activeInstance: java.lang.ref.WeakReference<VirtualContentProvider>? = null

        @JvmStatic
        fun clearInMemoryState() {
            val instance = activeInstance?.get() ?: return
            synchronized(instance) {
                try {
                    instance.remotes?.clear()
                    instance.configModifiedTimestamp = 0L
                    instance.configFileLength = -1L
                    instance.configCacheGen = -1L
                    instance.rcdAvailable = false
                    instance.rcd = null
                    if (instance::remoteState.isInitialized) {
                        instance.remoteState.clearCache()
                    }
                } catch (_: Exception) {
                }
            }
        }

        @VisibleForTesting
        internal fun isSafeDocumentId(documentId: String): Boolean {
            if (documentId.isEmpty() || documentId.contains('\\') || documentId.contains('\u0000')) return false
            if (documentId.any { it.code < 0x20 || it.code == 0x7F }) return false
            if (documentId == ROOT_DOC_ID || documentId == ROOT_DOC_PREFIX) return true
            val colonIdx = documentId.indexOf(':')
            if (colonIdx <= 0) return false
            val prefixPart = documentId.substring(0, colonIdx)
            if (prefixPart.contains("//") || prefixPart.split('/').any { it == "." || it == ".." }) return false
            val pathPart = documentId.substring(colonIdx + 1)
            if (pathPart.contains("//")) return false
            return pathPart.split('/').none { it == "." || it == ".." }
        }

        @VisibleForTesting
        internal fun getRemoteName(documentId: String): String {
            val nameEnd = documentId.indexOf(':')
            if (nameEnd <= 0) throw IllegalArgumentException("Malformed documentId: $documentId")
            var nameStart = documentId.lastIndexOf('/') + 1
            if (nameStart > nameEnd) {
                nameStart = 0
            }
            return documentId.substring(nameStart, nameEnd)
        }

        private fun getRcloneFullPath(documentId: String): String {
            val remoteName = getRemoteName(documentId)
            var path = ""
            var pathStart = documentId.indexOf(':') + 1
            if (pathStart < documentId.length) {
                if (documentId[pathStart] == '/') pathStart++
                path = documentId.substring(pathStart)
            }
            return "$remoteName:$path"
        }

        internal fun getChildName(documentId: String): String {
            var lastSlash = documentId.lastIndexOf('/')
            val endsWithSlash = documentId.length - 1 == lastSlash
            if (endsWithSlash) {
                lastSlash = documentId.lastIndexOf('/', lastSlash - 1)
            }
            val colon = documentId.indexOf(':')
            val firstSlash = documentId.indexOf('/', colon)
            if (lastSlash > colon) {
                return when {
                    !endsWithSlash -> documentId.substring(lastSlash + 1)
                    firstSlash in (colon + 1)..lastSlash -> documentId.substring(lastSlash + 1, documentId.length - 1)
                    else -> documentId
                }
            }
            return if (documentId.length - 1 <= colon) documentId else documentId.substring(colon + 1)
        }

        @VisibleForTesting
        internal fun getParent(documentId: String): String {
            var lastSlash = documentId.lastIndexOf('/')
            val endsWithSlash = documentId.length - 1 == lastSlash
            if (endsWithSlash) {
                lastSlash = documentId.lastIndexOf('/', lastSlash - 1)
            }
            val colon = documentId.indexOf(':')
            val firstSlash = documentId.indexOf('/', colon)
            if (lastSlash > colon) {
                return when {
                    !endsWithSlash -> documentId.substring(0, lastSlash)
                    firstSlash in (colon + 1)..lastSlash -> documentId.substring(0, lastSlash)
                    else -> documentId
                }
            }
            return if (documentId.length - 1 <= colon) documentId else documentId.substring(0, colon + 1)
        }

        @VisibleForTesting
        internal fun getTargetDocumentId(srcDocumentId: String, targetParentDocId: String): String {
            throwOnRootId(srcDocumentId)
            throwOnRootId(targetParentDocId)
            val childName = getChildName(srcDocumentId)
            return if (targetParentDocId.endsWith('/')) {
                targetParentDocId + childName
            } else {
                "$targetParentDocId/$childName"
            }
        }

        @VisibleForTesting
        internal fun getTargetByChild(parentDocId: String, childName: String): String =
            if (parentDocId.endsWith('/')) parentDocId + childName else "$parentDocId/$childName"

        @VisibleForTesting
        internal fun getRclonePath(documentId: String): String {
            var idx = documentId.indexOf(':')
            if (idx == -1 || idx + 1 >= documentId.length) return ""
            if (documentId[idx + 1] == '/') idx++
            return if (idx + 1 <= documentId.length) documentId.substring(idx + 1) else ""
        }

        @VisibleForTesting
        internal fun getNoRootId(rootedDocumentId: String): String {
            if (!rootedDocumentId.startsWith(ROOT_DOC_PREFIX)) {
                throw IllegalArgumentException("Invalid document id: $rootedDocumentId")
            }
            return rootedDocumentId.substring(ROOT_DOC_PREFIX.length)
        }

        @VisibleForTesting
        internal fun getRootedDocumentId(unrootedDocumentId: String): String =
            if (unrootedDocumentId.startsWith(ROOT_DOC_PREFIX)) unrootedDocumentId else ROOT_DOC_PREFIX + unrootedDocumentId

        @VisibleForTesting
        internal fun getShortId(documentIdMaybeMalformed: String): String {
            var current = documentIdMaybeMalformed
            var extraneousRoots = -1
            while (current.startsWith(ROOT_DOC_PREFIX)) {
                current = getNoRootId(current)
                extraneousRoots++
            }
            if (extraneousRoots > 0) {
                FLog.w(TAG, "getNormalRootId: documentId malformed, multiple root doc id: %d", extraneousRoots)
            }
            return current
        }

        @VisibleForTesting
        internal fun isRemoteDocument(rootedDocumentId: String): Boolean =
            rootedDocumentId.startsWith(ROOT_DOC_PREFIX) &&
                rootedDocumentId.indexOf(':') == rootedDocumentId.length - 1 &&
                rootedDocumentId.lastIndexOf('/') == ROOT_DOC_PREFIX.length - 1

        @VisibleForTesting
        internal fun buildUriFromId(rootedId: String): Uri =
            DocumentsContract.buildDocumentUri(BuildConfig.VCP_AUTHORITY, getRootedDocumentId(rootedId))

        @VisibleForTesting
        internal fun buildUriFromRemote(remoteName: String): Uri =
            DocumentsContract.buildDocumentUri(BuildConfig.VCP_AUTHORITY, getRootedDocumentId("$remoteName:"))

        @VisibleForTesting
        internal fun buildRemotesUri(): Uri =
            DocumentsContract.buildDocumentUri(BuildConfig.VCP_AUTHORITY, ROOT_DOC_ID)

        private fun throwOnRootId(documentId: String) {
            if (documentId.startsWith("$ROOT_DOC_ID/")) {
                throw DocumentIdException()
            }
        }

        @VisibleForTesting
        internal fun getRelativeItemPath(path: String): String =
            if (path.startsWith("/")) path else "/$path"
    }
}
