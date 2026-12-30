package io.github.x0b.safdav.saf

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import io.github.x0b.safdav.file.FileAccessError
import io.github.x0b.safdav.file.ItemAccess
import io.github.x0b.safdav.file.ItemExistsException
import io.github.x0b.safdav.file.ItemNotFoundException
import io.github.x0b.safdav.file.SafException
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.UnsupportedEncodingException
import java.net.URLEncoder

/**
 * A variant of an access provider using lower level DocumentsContract and ContentResolver#query apis.
 * Should be faster than the DocumentFile based access methods.
 */
class DocumentsContractAccess(private val context: Context) : ItemAccess<SafFastItem> {
    private val sfa = SafFileAccess(context)

    override fun createFile(
        uri: Uri,
        name: String,
        mimeType: String,
        content: InputStream,
        len: Long
    ): SafFastItem {
        val parentUri = getParent(uri)
        return try {
            val fileUri = DocumentsContract.createDocument(
                context.contentResolver,
                parentUri,
                mimeType,
                name.ifEmpty { getDisplayName(uri) }
            ) ?: throw FileAccessError()
            try {
                sfa.writeFile(fileUri, content, len)
                return readMeta(fileUri)
            } catch (writeErr: Exception) {
                try {
                    DocumentsContract.deleteDocument(context.contentResolver, fileUri)
                } catch (_: Exception) {
                }
                throw writeErr
            }
        } catch (e: FileNotFoundException) {
            throw ItemNotFoundException(e)
        }
    }

    override fun createDirectory(uri: Uri) {
        try {
            readMeta(uri)
        } catch (e: ItemNotFoundException) {
            try {
                DocumentsContract.createDocument(
                    context.contentResolver,
                    getParent(uri),
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    getDisplayName(uri)
                ) ?: throw FileAccessError()
            } catch (en: FileNotFoundException) {
                throw ItemNotFoundException(en)
            }
            return
        }
        throw ItemExistsException()
    }

    override fun deleteItem(uri: Uri) {
        try {
            if (!DocumentsContract.deleteDocument(context.contentResolver, buildHierarchicalDocumentsUri(uri))) {
                throw FileAccessError()
            }
        } catch (e: FileNotFoundException) {
            throw ItemNotFoundException(e)
        }
    }

    override fun copyItem(srcUri: Uri, dstUri: Uri) {
        sfa.copyItem(srcUri, dstUri)
    }

    override fun moveItem(item: Uri, target: Uri) {
        val srcUri = buildHierarchicalDocumentsUri(item)
        val srcParentUri = getParent(item)
        val dstParentUri = getParent(target)

        if (srcParentUri == dstParentUri) {
            renameItem(item, target)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                val movedUri = DocumentsContract.moveDocument(context.contentResolver, srcUri, srcParentUri, dstParentUri)
                    ?: throw FileAccessError()
                val srcName = getDisplayName(item)
                val dstName = getDisplayName(target)
                if (srcName != dstName) {
                    val renamed = try {
                        DocumentsContract.renameDocument(context.contentResolver, movedUri, dstName)
                    } catch (renameErr: Exception) {
                        try {
                            DocumentsContract.moveDocument(context.contentResolver, movedUri, dstParentUri, srcParentUri)
                        } catch (_: Exception) {
                        }
                        throw renameErr
                    }
                    if (renamed == null) {
                        try {
                            DocumentsContract.moveDocument(context.contentResolver, movedUri, dstParentUri, srcParentUri)
                        } catch (_: Exception) {
                        }
                        throw FileAccessError()
                    }
                }
            } catch (e: FileNotFoundException) {
                throw ItemNotFoundException(e)
            }
        } else {
            sfa.moveItem(item, target)
        }
    }

    override fun renameItem(item: Uri, target: Uri) {
        val documentUri = buildHierarchicalDocumentsUri(item)
        try {
            DocumentsContract.renameDocument(context.contentResolver, documentUri, getDisplayName(target))
                ?: throw FileAccessError()
        } catch (e: FileNotFoundException) {
            throw ItemNotFoundException(e)
        }
    }

    override fun list(uri: Uri): List<SafFastItem> {
        val contentResolver = context.contentResolver
        val docUri = if (DocumentsContract.isDocumentUri(context, uri)) uri else buildHierarchicalDocumentsUri(uri)
        val childDocsUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            docUri,
            DocumentsContract.getDocumentId(docUri)
        )
        val results = ArrayList<SafFastItem>()

        try {
            contentResolver.query(
                childDocsUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                    DocumentsContract.Document.COLUMN_SIZE
                ),
                null,
                null,
                null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val documentId = cursor.getString(0)
                    var mimeType = cursor.getString(2)
                    var isDirectory = false
                    if (DocumentsContract.Document.MIME_TYPE_DIR == mimeType) {
                        mimeType = "inode/directory"
                        isDirectory = true
                    }
                    val lastMod = if (cursor.isNull(3)) 0L else cursor.getLong(3)
                    val size = if (cursor.isNull(4)) -1L else cursor.getLong(4)
                    results.add(
                        SafFastItem(
                            DocumentsContract.buildDocumentUriUsingTree(docUri, documentId),
                            cursor.getString(1),
                            mimeType,
                            lastMod,
                            size,
                            isDirectory
                        )
                    )
                }
            } ?: throw FileAccessError(IllegalStateException("Null cursor listing $childDocsUri"))
        } catch (e: SecurityException) {
            throw e
        } catch (e: SafException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed query: $e")
            throw FileAccessError(e)
        }
        return results
    }

    override fun readFile(documentUri: SafFastItem): InputStream? = try {
        context.contentResolver.openInputStream(documentUri.uri)
    } catch (e: FileNotFoundException) {
        throw ItemNotFoundException(e)
    }

    override fun readMeta(uri: Uri, includeChildren: Boolean): SafFastItem {
        val contentResolver = context.contentResolver
        val docUri = buildHierarchicalDocumentsUri(uri)
        try {
            contentResolver.query(
                docUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                    DocumentsContract.Document.COLUMN_SIZE
                ),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToNext()) {
                    val documentId = cursor.getString(0)
                    var mimeType = cursor.getString(2) ?: fixMimeType(uri)
                    var isDirectory = false
                    var childItems: List<SafFastItem>? = null
                    if (DocumentsContract.Document.MIME_TYPE_DIR == mimeType) {
                        mimeType = "inode/directory"
                        isDirectory = true
                        if (includeChildren) {
                            val childUri = DocumentsContract.buildDocumentUriUsingTree(docUri, documentId)
                            childItems = list(childUri)
                        }
                    }
                    val lastMod = if (cursor.isNull(3)) 0L else cursor.getLong(3)
                    val size = if (cursor.isNull(4)) -1L else cursor.getLong(4)
                    return SafFastItem(
                        DocumentsContract.buildDocumentUriUsingTree(docUri, documentId),
                        cursor.getString(1),
                        mimeType,
                        lastMod,
                        size,
                        isDirectory,
                        childItems
                    )
                }
            } ?: throw ItemNotFoundException()
        } catch (e: IllegalArgumentException) {
            throw ItemNotFoundException(e)
        } catch (e: ItemNotFoundException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed query: $e")
            throw FileAccessError(e)
        }
        throw ItemNotFoundException()
    }

    private fun fixMimeType(uri: Uri): String {
        // Ensure that seafile libraries are handled like a folder.
        var mimeType = "application/octet-stream"
        if (uri.authority == "com.seafile.seadroid2") {
            val file = DocumentFile.fromTreeUri(context, buildHierarchicalDocumentsUri(uri))
            if (file != null && !file.isFile) {
                mimeType = DocumentsContract.Document.MIME_TYPE_DIR
            }
        }
        return mimeType
    }

    override fun writeFile(documentUri: Uri, stream: InputStream, len: Long) {
        sfa.writeFile(buildHierarchicalDocumentsUri(documentUri), stream, len)
    }

    private fun getParent(uri: Uri): Uri = buildHierarchicalDocumentsUri(uri, true)

    private fun buildHierarchicalDocumentsUri(uri: Uri, buildParent: Boolean = false): Uri {
        if (!buildParent && DocumentsContract.isDocumentUri(context, uri)) {
            return uri
        }
        if (uri.authority != ProviderPaths.ANDROID_PROVIDER_AUTHORITY) {
            return if (buildParent) {
                val path = uri.path.orEmpty().trimEnd('/')
                val lastSlash = path.lastIndexOf('/')
                if (lastSlash > 0) {
                    val parentCandidate = uri.buildUpon().path(path.substring(0, lastSlash)).build()
                    try {
                        return treeWalkCompat(parentCandidate)
                    } catch (_: Exception) {
                    }
                }
                val doc = DocumentFile.fromTreeUri(context, uri)
                val parent = doc?.parentFile
                    ?: throw SafException("Cannot resolve parent directory for third-party provider: $uri")
                parent.uri
            } else {
                // This is a third-party provider. Follow documented semantics.
                treeWalkCompat(uri)
            }
        }
        val path = uri.path ?: throw SafException("Unsupported DocumentsProvider: $uri")
        val treeIndex = path.indexOf("/tree/")
        if (treeIndex != 0) {
            throw SafException("Unsupported DocumentsProvider: $uri")
        }
        val docMarker = path.indexOf("/document/", 6)
        if (docMarker > 0) {
            val treePart = path.substring(6, docMarker)
            // uri.path is already decoded once; do not decode again to avoid double-encoding bypasses.
            val docIdRaw = path.substring(docMarker + "/document/".length)
            val docSep = docIdRaw.indexOf(':')
            if (docSep >= 0) {
                val volumeRaw = docIdRaw.substring(0, docSep + 1)
                val mediaRaw = docIdRaw.substring(docSep + 1).trimStart('/')
                val resolvedMedia = if (buildParent) {
                    val trimmed = mediaRaw.trimEnd('/')
                    val parentSep = trimmed.lastIndexOf('/')
                    if (parentSep > 0) encodeMediaPath(trimmed.substring(0, parentSep)) else ""
                } else {
                    if (mediaRaw.isEmpty()) "" else encodeMediaPath(mediaRaw)
                }
                val encodedTree = URLEncoder.encode(treePart, "UTF-8").replace("+", "%20")
                val encodedVol = URLEncoder.encode(volumeRaw, "UTF-8").replace("+", "%20")
                return Uri.parse("${uri.scheme}://${uri.authority}/tree/$encodedTree/document/$encodedVol$resolvedMedia")
            }
        }
        var sep = path.indexOf(':', 6)
        if (sep == -1) {
            sep = path.indexOf('/', 6)
        }
        if (sep != -1) {
            try {
                val targetDocPath = path.substring(6)
                val targetDocId = targetDocPath.trimEnd('/')
                val bestGrantedTreeId = resolveBestGrantedTreeId(uri.authority, targetDocId)
                val rawTreeId = bestGrantedTreeId ?: path.substring(6, sep + 1)
                val encodedTree = URLEncoder.encode(rawTreeId, "UTF-8").replace("+", "%20")

                val volumeRaw = path.substring(6, sep + 1)
                val encodedVolume = URLEncoder.encode(volumeRaw, "UTF-8").replace("+", "%20")
                val pathRaw = path.substring(sep + 1).trimStart('/')
                var mediaPath = if (pathRaw.isEmpty()) "" else encodeMediaPath(pathRaw)

                if (buildParent) {
                    var parentSep = pathRaw.lastIndexOf('/')
                    if (parentSep == pathRaw.length - 1 && parentSep >= 0) {
                        parentSep = pathRaw.lastIndexOf('/', parentSep - 1)
                    }
                    mediaPath = if (parentSep > 0) {
                        encodeMediaPath(pathRaw.substring(0, parentSep))
                    } else {
                        ""
                    }
                }
                return Uri.parse("${uri.scheme}://${uri.authority}/tree/$encodedTree/document/$encodedVolume$mediaPath")
            } catch (e: UnsupportedEncodingException) {
                throw RuntimeException("UTF-8 not available")
            }
        }
        throw SafException("Unsupported DocumentsProvider: $uri")
    }

    private fun resolveBestGrantedTreeId(authority: String?, targetDocId: String): String? {
        if (authority == null) return null
        var best: String? = null
        for (perm in context.contentResolver.persistedUriPermissions) {
            val permUri = perm.uri
            if (permUri.authority != authority) continue
            val permPath = permUri.path ?: continue
            if (!permPath.startsWith("/tree/")) continue
            val candidate = Uri.decode(permPath.substring("/tree/".length)).trimEnd('/')
            val matches = targetDocId == candidate ||
                targetDocId.startsWith("$candidate/") ||
                (candidate.endsWith(":") && targetDocId.startsWith(candidate))
            if (matches && (best == null || candidate.length > best.length)) {
                best = candidate
            }
        }
        return best
    }

    private fun getDisplayName(uri: Uri): String {
        val segments = uri.pathSegments
        val path = uri.path ?: ""
        var rootSep = -1
        var displayName = if (segments.size >= 3) {
            segments[segments.size - 1]
        } else if (path.indexOf(':', 6).also { rootSep = it } != -1 ||
            path.indexOf('/', 6).also { rootSep = it } != -1
        ) {
            path.substring(rootSep + 1)
        } else if (segments.isNotEmpty()) {
            segments[segments.size - 1]
        } else {
            ""
        }

        if (displayName.lastIndexOf('/') == displayName.length - 1 && displayName.isNotEmpty()) {
            displayName = displayName.substring(0, displayName.length - 1)
        }

        return Uri.decode(displayName).trimEnd('/').substringAfterLast('/').substringAfterLast(':')
    }

    private fun treeWalkCompat(uri: Uri): Uri {
        val baseUri = DocumentsContract.buildTreeDocumentUri(
            uri.authority,
            DocumentsContract.getTreeDocumentId(uri)
        )
        var subFolder = DocumentFile.fromTreeUri(context, baseUri)?.uri ?: baseUri
        val path = uri.path ?: return subFolder
        val basePath = baseUri.path ?: ""
        if (!path.startsWith(basePath)) {
            throw ItemNotFoundException()
        }
        val mediaPath = path.substring(basePath.length)
        val directories = mediaPath.split("/")
        for (directory in directories) {
            if (directory.isEmpty()) {
                continue
            }
            val items = list(subFolder)
            var matched: Uri? = null
            for (item in items) {
                if (directory == item.name) {
                    matched = item.uri
                    break
                }
            }
            subFolder = matched ?: throw ItemNotFoundException()
        }
        return subFolder
    }

    private fun encodeMediaPath(raw: String): String =
        raw.split("/").joinToString("%2F") { seg ->
            URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
        }

    companion object {
        private const val TAG = "DocumentsContractAccess"
    }
}
