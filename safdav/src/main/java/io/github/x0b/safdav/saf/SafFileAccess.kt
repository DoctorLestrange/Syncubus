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
                val dstName = dstUri.lastPathSegment ?: throw FileAccessError()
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
        val newName = target.lastPathSegment ?: throw FileAccessError()
        if (!srcFile.renameTo(newName)) {
            throw FileAccessError()
        }
    }

    private fun buildRoot(uri: Uri): DocumentFile? {
        val path = uri.path ?: return null
        val uriStr = uri.toString().replace("%3A", ":")
        val persisted = context.contentResolver.persistedUriPermissions
            .map { it.uri }
            .firstOrNull { permUri ->
                val permStr = permUri.toString().replace("%3A", ":")
                uriStr == permStr || uriStr.startsWith("$permStr/") || (permStr.endsWith(":") && uriStr.startsWith(permStr))
            }
        if (persisted != null) {
            return DocumentFile.fromTreeUri(context, persisted)
        }
        val colon = path.indexOf(':')
        if (colon < 0) return DocumentFile.fromTreeUri(context, uri)
        val root = Uri.Builder()
            .scheme(uri.scheme)
            .authority(uri.authority)
            .path(path.substring(0, colon + 1))
            .build()
        return DocumentFile.fromTreeUri(context, root)
    }

    internal fun treeWalk(uri: Uri, parentDirIfNotExist: Boolean): DocumentFile? {
        var subFolder = buildRoot(uri) ?: return null
        val path = uri.path ?: return null
        val colon = path.indexOf(':')
        val mediaPath = if (colon >= 0) path.substring(colon + 1) else return null
        val directories = mediaPath.split("/").filter { it.isNotEmpty() }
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
        var subFolder = buildRoot(uri) ?: return null
        val path = uri.path ?: return null
        val colon = path.indexOf(':')
        val mediaPath = if (colon >= 0) path.substring(colon + 1).trim('/') else return null
        if (mediaPath.isEmpty()) {
            throw ItemExistsException()
        }
        val directories = mediaPath.split("/")
        for (directory in directories) {
            if (directory.isEmpty()) continue
            var file = subFolder.findFile(directory)
            if (file == null) {
                file = subFolder.createDirectory(directory)
            }
            subFolder = file ?: return null
        }
        return subFolder
    }
}
