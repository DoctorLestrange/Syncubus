package io.github.x0b.safdav.saf

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.documentfile.provider.DocumentFile
import io.github.x0b.safdav.file.FileAccessError
import io.github.x0b.safdav.file.ItemAccess
import io.github.x0b.safdav.file.ItemExistsException
import io.github.x0b.safdav.file.ItemNotFoundException
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import kotlin.math.min

/**
 * Uses [DocumentFile] APIs to access files. This makes it incredibly
 * slow, but highly compatible against any DocumentProvider.
 */
class SafFileAccess(private val context: Context) : ItemAccess<SafFileItem> {

    override fun list(uri: Uri): List<SafFileItem> {
        val tree = DocumentFile.fromTreeUri(context, uri) ?: return emptyList()
        return tree.listFiles().map { SafFileItem(it) }
    }

    override fun readFile(documentUri: SafFileItem): InputStream? {
        val uri = documentUri.file.uri
        val resolver = context.contentResolver
        return try {
            val parcelFileDescriptor = resolver.openFileDescriptor(uri, "r")
                ?: throw FileAccessError()
            // AutoCloseInputStream owns and closes the underlying ParcelFileDescriptor when the stream closes.
            ParcelFileDescriptor.AutoCloseInputStream(parcelFileDescriptor)
        } catch (e: IOException) {
            null
        }
    }

    override fun readMeta(uri: Uri, includeChildren: Boolean): SafFileItem {
        val path = uri.path
        return if (path != null && path.endsWith(":")) {
            // Only Root URIs can be used to build from tree
            val tree = DocumentFile.fromTreeUri(context, uri) ?: throw ItemNotFoundException()
            SafFileItem(tree)
        } else {
            val file = treeWalk(uri, false) ?: throw ItemNotFoundException()
            SafFileItem(file)
        }
    }

    override fun writeFile(documentUri: Uri, stream: InputStream, len: Long) {
        val existing = treeWalk(documentUri, false)
        val parent = treeWalk(documentUri, true)
        if (existing != null && parent != null && !existing.isDirectory && !existing.name.isNullOrBlank()) {
            val origName = existing.name!!
            val mimeType = existing.type ?: "application/octet-stream"
            val tempFile = parent.createFile(mimeType, ".syncubus_put_${java.util.UUID.randomUUID()}")
            if (tempFile != null) {
                var streamOk = false
                try {
                    writeToUriDirect(tempFile.uri, stream, len)
                    streamOk = true
                } finally {
                    if (!streamOk) {
                        try { tempFile.delete() } catch (_: Exception) {}
                    }
                }
                val backupName = ".syncubus_put_bak_${java.util.UUID.randomUUID()}"
                if (existing.renameTo(backupName)) {
                    if (tempFile.renameTo(origName)) {
                        try { existing.delete() } catch (_: Exception) {}
                        return
                    } else {
                        try { existing.renameTo(origName) } catch (_: Exception) {}
                        try { tempFile.delete() } catch (_: Exception) {}
                        throw FileAccessError()
                    }
                } else {
                    try { tempFile.delete() } catch (_: Exception) {}
                    throw FileAccessError()
                }
            }
        }
        writeToUriDirect(documentUri, stream, len)
    }

    private fun writeToUriDirect(documentUri: Uri, stream: InputStream, len: Long) {
        try {
            val os = context.contentResolver.openOutputStream(documentUri, "wt") ?: throw FileAccessError()
            os.use { out ->
                if (len == 0L) {
                    return
                }
                val buffer = ByteArray(65536)
                if (len < 0L) {
                    // Chunked / unknown length upload: drain stream until EOF.
                    while (true) {
                        val blen = stream.read(buffer)
                        if (blen == -1) break
                        out.write(buffer, 0, blen)
                    }
                    return
                }
                var remaining = len
                while (remaining > 0L) {
                    val toRead = min(buffer.size.toLong(), remaining).toInt()
                    val blen = stream.read(buffer, 0, toRead)
                    if (blen == -1) {
                        throw IOException("Premature EOF while writing file ($remaining bytes remaining)")
                    }
                    out.write(buffer, 0, blen)
                    remaining -= blen
                }
            }
        } catch (e: FileNotFoundException) {
            throw ItemNotFoundException()
        } catch (e: IOException) {
            throw FileAccessError(e)
        }
    }

    fun createFile(uri: Uri, name: String, mimeType: String): SafFileItem {
        val parent = treeWalk(uri, true) ?: throw FileAccessError()
        val file = parent.createFile(mimeType, name) ?: throw FileAccessError()
        return SafFileItem(file)
    }

    override fun createFile(
        uri: Uri,
        name: String,
        mimeType: String,
        content: InputStream,
        len: Long
    ): SafFileItem {
        val item = createFile(uri, name, mimeType)
        try {
            writeFile(item.file.uri, content, len)
        } catch (e: Exception) {
            try {
                item.file.delete()
            } catch (_: Exception) {
            }
            throw e
        }
        return item
    }

    override fun createDirectory(uri: Uri) {
        // TODO: technically a WebDAV violation (fail with 409 Conflict missing)
        //  https://tools.ietf.org/html/rfc4918#section-9.3
        treeCreate(uri) ?: throw FileAccessError()
    }

    override fun deleteItem(uri: Uri) {
        val file = treeWalk(uri, false) ?: throw ItemNotFoundException()
        if (!file.delete()) {
            throw FileAccessError()
        }
    }

    override fun copyItem(srcUri: Uri, dstUri: Uri) {
        val srcFile = treeWalk(srcUri, false) ?: throw ItemNotFoundException()
        try {
            val srcStream = readFile(SafFileItem(srcFile)) ?: throw FileAccessError()
            srcStream.use { stream ->
            val rawName = dstUri.lastPathSegment ?: throw FileAccessError()
            val afterVol = rawName.trimEnd('/').substringAfter('/')
            val dstName = if (rawName.contains(':') && !afterVol.contains('/')) afterVol.substringAfter(':') else rawName.trimEnd('/').substringAfterLast('/')
            if (dstName.isEmpty() || dstName == "." || dstName == ".." || dstName.contains('\u0000') || dstName.contains('\\')) {
                throw FileAccessError()
            }
            val mimeType = srcFile.type ?: "application/octet-stream"
            createFile(dstUri, dstName, mimeType, stream, srcFile.length())
        }
        } catch (e: IOException) {
            throw FileAccessError(e)
        }
    }

    override fun moveItem(item: Uri, target: Uri) {
        if (item == target) {
            return
        }
        val srcFile = treeWalk(item, false)
        val dstDir = treeWalk(target, true)
        if (srcFile == null || dstDir == null) {
            throw ItemNotFoundException()
        }
        if (srcFile.isDirectory) {
            throw FileAccessError()
        }
        copyItem(item, target)
        if (!srcFile.delete()) {
            throw FileAccessError()
        }
    }

    override fun renameItem(item: Uri, target: Uri) {
        val srcFile = treeWalk(item, false) ?: throw ItemNotFoundException()
        val rawName = target.lastPathSegment ?: throw FileAccessError()
        val afterVol = rawName.trimEnd('/').substringAfter('/')
        val newName = if (rawName.contains(':') && !afterVol.contains('/')) afterVol.substringAfter(':') else rawName.trimEnd('/').substringAfterLast('/')
        if (newName.isEmpty() || newName == "." || newName == ".." || newName.contains('\u0000') ||
            newName.contains('\\') || !srcFile.renameTo(newName)
        ) {
            throw FileAccessError()
        }
    }

    private fun normalizeDocId(uri: Uri): String? {
        val decodedPath = uri.path ?: return null
        if (decodedPath.contains('\u0000') || decodedPath.contains('\\')) return null
        val docMarker = decodedPath.indexOf("/document/")
        if (docMarker >= 0 && (docMarker == 0 || decodedPath.startsWith("/tree/"))) {
            return decodedPath.substring(docMarker + "/document/".length)
        }
        if (decodedPath.startsWith("/tree/")) {
            return decodedPath.substring("/tree/".length)
        }
        return decodedPath.trimStart('/')
    }

    private fun resolveBestRoot(uri: Uri): Pair<DocumentFile, String>? {
        val targetDocId = normalizeDocId(uri) ?: return null
        val targetAuthority = uri.authority
        var bestUri: Uri? = null
        var bestDocId: String? = null
        for (perm in context.contentResolver.persistedUriPermissions) {
            val permUri = perm.uri
            if (targetAuthority != null && permUri.authority != targetAuthority) continue
            val candidate = normalizeDocId(permUri) ?: continue
            val matches = targetDocId == candidate ||
                targetDocId.startsWith("$candidate/") ||
                (candidate.endsWith(":") && targetDocId.startsWith(candidate))
            if (matches && (bestDocId == null || candidate.length > bestDocId.length)) {
                bestDocId = candidate
                bestUri = permUri
            }
        }
        if (bestUri != null && bestDocId != null) {
            val doc = DocumentFile.fromTreeUri(context, bestUri) ?: return null
            return doc to bestDocId
        }
        val colon = targetDocId.indexOf(':')
        if (colon < 0) {
            val doc = DocumentFile.fromTreeUri(context, uri) ?: return null
            return doc to ""
        }
        val rootDocId = targetDocId.substring(0, colon + 1)
        val root = Uri.Builder()
            .scheme(uri.scheme)
            .authority(uri.authority)
            .path("/tree/$rootDocId")
            .build()
        val doc = DocumentFile.fromTreeUri(context, root) ?: return null
        return doc to rootDocId
    }

    private fun relativeSegments(uri: Uri, matchedRootDocId: String): List<String>? {
        val targetDocId = normalizeDocId(uri) ?: return null
        val relative = when {
            matchedRootDocId.isEmpty() -> targetDocId.substringAfter(':', "")
            targetDocId == matchedRootDocId -> ""
            matchedRootDocId.endsWith(":") && targetDocId.startsWith(matchedRootDocId) ->
                targetDocId.removePrefix(matchedRootDocId)
            targetDocId.startsWith("$matchedRootDocId/") ->
                targetDocId.removePrefix("$matchedRootDocId/")
            else -> targetDocId.substringAfter(':', "")
        }
        val segs = relative.split('/').filter { it.isNotEmpty() }
        if (segs.any { it == "." || it == ".." || it.contains('\u0000') || it.contains('\\') }) {
            return null
        }
        return segs
    }

    internal fun treeWalk(uri: Uri, parentDirIfNotExist: Boolean): DocumentFile? {
        val (rootDoc, matchedPrefix) = resolveBestRoot(uri) ?: return null
        var subFolder = rootDoc
        val directories = relativeSegments(uri, matchedPrefix) ?: return null
        for ((index, directory) in directories.withIndex()) {
            val file = subFolder.findFile(directory)
            if (file == null) {
                return if (parentDirIfNotExist && index == directories.lastIndex) subFolder else null
            }
            subFolder = file
        }
        return subFolder
    }

    private fun treeCreate(uri: Uri): DocumentFile? {
        val (rootDoc, matchedPrefix) = resolveBestRoot(uri) ?: return null
        var subFolder = rootDoc
        val directories = relativeSegments(uri, matchedPrefix) ?: return null
        if (directories.isEmpty()) {
            throw ItemExistsException()
        }
        for (directory in directories) {
            var file = subFolder.findFile(directory)
            if (file == null) {
                file = subFolder.createDirectory(directory)
            }
            subFolder = file ?: return null
        }
        return subFolder
    }
}
