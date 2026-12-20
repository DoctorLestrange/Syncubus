package io.github.x0b.safdav

import android.content.Context
import android.net.Uri
import io.github.x0b.safdav.file.ItemAccess
import io.github.x0b.safdav.file.SafItem
import io.github.x0b.safdav.saf.DocumentsContractAccess
import io.github.x0b.safdav.saf.ProviderPaths
import io.github.x0b.safdav.saf.SafFastItem

/**
 * Access safdav methods without HTTP overhead. Useful for file operations where
 * both source and target are SAF-accessible.
 */
class SafDirectServer internal constructor(context: Context) {
    private val itemAccess: ItemAccess<SafFastItem> = DocumentsContractAccess(context)
    private val providerPaths: ProviderPaths = ProviderPaths(context)

    /**
     * Get the contents of a directory (or a list of permissions/drives as root)
     */
    fun list(path: String): List<SafItem> {
        val uri = providerPaths.getUriByMappedPath(path)
        return itemAccess.list(uri)
    }

    /**
     * Create a directory.
     */
    fun createDirectory(path: String) {
        val uri = providerPaths.getUriByMappedPath(path)
        itemAccess.createDirectory(uri)
    }

    /**
     * "Upload" or "Download" a file or directory
     */
    fun copyItem(srcPath: String, dstPath: String) {
        val srcUri = providerPaths.getUriByMappedPath(srcPath)
        val dstUri = providerPaths.getUriByMappedPath(dstPath)
        itemAccess.copyItem(srcUri, dstUri)
    }

    /**
     * Delete an item
     */
    fun delete(path: String) {
        val itemUri = providerPaths.getUriByMappedPath(path)
        itemAccess.deleteItem(itemUri)
    }

    /**
     * Get a content uri from a SafDAV server uri
     * @throws io.github.x0b.safdav.file.ItemNotFoundException if the uri is not accessible
     */
    fun getContentUri(safDavUri: String): Uri = providerPaths.getUriByMappedPath(safDavUri)

    fun getDocumentUri(safDavUri: String): Uri {
        val itemUri = providerPaths.getUriByMappedPath(safDavUri)
        return itemAccess.readMeta(itemUri).uri
    }
}
