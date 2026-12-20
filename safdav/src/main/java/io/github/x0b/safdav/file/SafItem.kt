package io.github.x0b.safdav.file

import android.net.Uri

interface SafItem {
    /**
     * Provide a link to retrieve this item
     */
    val link: String

    /**
     * Get the last modified date as RFC 850/1123-Formatted string
     */
    val lastModified: String

    /**
     * Creation date if available, otherwise alias to [lastModified]
     */
    val creationDate: String

    /**
     * Returns the item size. If the item is not a file, -1/0 may be returned
     */
    val contentLength: String

    /**
     * Get the name of the file for display purposes.
     */
    val name: String?

    /**
     * Get an appropriate file type as mime type
     */
    val contentType: String

    /**
     * Indicate if the item may contain any child item. If children.size > 0, this should be true
     */
    val isCollection: Boolean

    /**
     * Return a version token. May be derived from or aliased to [lastModified]
     */
    val eTag: String

    /**
     * Indicate the HTTP status to be set for the file
     */
    val status: String

    /**
     * Get item length in bytes
     */
    val length: Long

    /**
     * Return any children of this item
     */
    val children: List<SafItem>

    /**
     * Get an uri that represents this item
     */
    val uri: Uri
}
