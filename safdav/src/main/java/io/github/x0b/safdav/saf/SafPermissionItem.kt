package io.github.x0b.safdav.saf

import android.content.UriPermission
import android.net.Uri
import io.github.x0b.safdav.file.SafItem
import io.github.x0b.safdav.saf.ProviderPaths.Companion.getPathForUri
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class SafPermissionItem : SafItem {
    private var permission: UriPermission? = null
    private var permissions: MutableList<SafPermissionItem>? = null
    private val rfc1123: SimpleDateFormat = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("GMT")
    }
    private val rfc3339: SimpleDateFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    /**
     * Create a permission holder for a single [UriPermission]
     */
    constructor(permission: UriPermission) {
        this.permission = permission
    }

    /**
     * Create a permission holder for a [List] of permissions
     */
    constructor(permissions: List<UriPermission>) {
        val list = ArrayList<SafPermissionItem>(permissions.size)
        for (perm in permissions) {
            list.add(SafPermissionItem(perm))
        }
        this.permissions = list
    }

    override val link: String
        get() {
            if (permission == null) return ""
            val seg = getPathForUri(uri).trimEnd('/')
            return java.net.URLEncoder.encode(seg, "UTF-8").replace("+", "%20") + "/"
        }

    override val lastModified: String
        get() {
            val perm = permission
            return rfc1123.format(Date(perm?.persistedTime ?: 0L))
        }

    override val creationDate: String
        get() {
            val perm = permission
            return rfc3339.format(Date(perm?.persistedTime ?: 0L))
        }

    override val contentLength: String
        get() = "-1"

    override val name: String?
        get() {
            val perm = permission ?: return "Storage Permissions"
            return perm.uri.encodedPath
        }

    override val contentType: String
        get() = "application/vnd.android.UriPermission"

    override val isCollection: Boolean
        get() = true

    override val eTag: String
        get() = permission?.persistedTime?.toString() ?: ""

    override val status: String
        get() = "HTTP/1.1 200 OK"

    override val length: Long
        get() = -1L

    override val children: List<SafItem>
        get() = permissions
            ?: throw UnsupportedOperationException("Individual permissions don't have any children")

    override val uri: Uri
        get() = permission!!.uri
}
