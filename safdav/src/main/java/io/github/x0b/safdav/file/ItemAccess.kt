package io.github.x0b.safdav.file

import android.net.Uri
import java.io.InputStream

/**
 * Contract for item access.
 *
 * Keep close attention to whether they are
 * permission style Uris (uri format as granted by OPEN_DOCUMENT_TREE) or
 * document style Uris (uri format as used to access document items).
 */
interface ItemAccess<T : SafItem> {
    /**
     * List items in a folder or folder-like collection
     * @param uri a permission style uri representing a directory
     */
    fun list(uri: Uri): List<SafItem>

    /**
     * Get an InputStream for a file
     * @param documentUri a document style file [Uri]
     */
    fun readFile(documentUri: T): InputStream?

    /**
     * Read file meta data
     * @param uri a permission style file [Uri]
     * @param includeChildren when true and [uri] is a directory, eagerly lists child items
     */
    fun readMeta(uri: Uri, includeChildren: Boolean = false): T

    /**
     * Write an InputStream to a file
     * @param documentUri document style file [Uri]
     * @param stream file content [InputStream]
     * @param len file length in bytes
     */
    fun writeFile(documentUri: Uri, stream: InputStream, len: Long)

    /**
     * Create a new file
     * @param uri permission style file [Uri] for the new file
     * @param name file name
     * @param mimeType file type, e.g. application/octet-stream
     * @param content file content [InputStream]
     * @param len file length in bytes
     */
    fun createFile(uri: Uri, name: String, mimeType: String, content: InputStream, len: Long): SafItem

    /**
     * Create a directory
     * @param uri permission style target uri
     */
    fun createDirectory(uri: Uri)

    /**
     * Delete an item
     * @param uri permission style uri of the item
     */
    fun deleteItem(uri: Uri)

    /**
     * Copy an item. If the item is a directory, all contents are copied
     * recursively. Uris are permission-style.
     */
    fun copyItem(srcUri: Uri, dstUri: Uri)

    /**
     * Move an item. Uris are permission-style.
     */
    fun moveItem(item: Uri, target: Uri)

    /**
     * Rename an item. Uris are permission-style.
     */
    fun renameItem(item: Uri, target: Uri)
}
