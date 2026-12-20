package io.github.x0b.safdav.saf

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.util.Log
import io.github.x0b.safdav.file.ItemNotFoundException
import io.github.x0b.safdav.file.SafItem
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class ProviderPaths(private val context: Context) {

    /**
     * Get the root folder (/). ProviderPaths ensures that underlying paths can be resolved using ContentProvider
     * URIs.
     */
    fun getSafRootDirectory(): SafItem {
        val permissions = context.contentResolver.persistedUriPermissions
        return SafPermissionItem(permissions)
    }

    /**
     * Translates a request path into a requestable content uri.
     */
    fun getUriByMappedPath(requestUri: String?): Uri {
        if (requestUri.isNullOrEmpty() || requestUri[0] != '/') {
            throw IllegalArgumentException("You must request an actual path permission, not $requestUri")
        }
        if (requestUri == "/") {
            throw IllegalArgumentException("Cannot resolve root path as a single permission URI")
        }
        val thirdParty = getUriThirdParty(requestUri)
        if (thirdParty != null) {
            return thirdParty
        }

        var path = requestUri.substring(1)
        val idx = requestUri.indexOf('/', 1)
        var pathExtra = ""
        if (idx != 1 && idx == path.length) {
            path = requestUri.substring(1, idx)
        }
        if (idx != -1 && idx < path.length - 1) {
            path = requestUri.substring(1, idx)
            pathExtra = requestUri.substring(idx)
        }

        val storedUri = permissionsByPath[path]
        if (storedUri != null) {
            return Uri.Builder()
                .scheme("content")
                .authority(storedUri.authority)
                .path((storedUri.path ?: "") + pathExtra)
                .build()
        }

        Log.v(TAG, "Rewriting URI: $requestUri")
        var rewritten = requestUri
        var trailingSlashPos = rewritten.lastIndexOf("/")
        val secondSlash = rewritten.indexOf("/", 1)
        if (trailingSlashPos == 0) {
            rewritten = "$rewritten:"
            trailingSlashPos = rewritten.length
        } else if (secondSlash != -1) {
            rewritten = rewritten.substring(0, secondSlash) + ':' + rewritten.substring(secondSlash + 1)
            trailingSlashPos = rewritten.length
        }
        val subPath = rewritten.substring(1, trailingSlashPos)

        val permissions = context.contentResolver.persistedUriPermissions
        for (permission in permissions) {
            val pathPrefix = ANDROID_EXTERNAL_STORAGE_PREFIX + subPath
            val permissionPath = permission.uri.toString().replace("%3A", ":")
            if (
                pathPrefix == permissionPath ||
                pathPrefix.startsWith("$permissionPath/") ||
                (permissionPath.endsWith(":") && pathPrefix.startsWith(permissionPath))
            ) {
                Log.v(TAG, "Rewrote URI to $pathPrefix")
                return Uri.Builder()
                    .scheme("content")
                    .authority(ANDROID_PROVIDER_AUTHORITY)
                    .path("/tree/$subPath")
                    .build()
            }
        }

        Log.w(TAG, "User has no (longer) access to the specfied URI")
        throw ItemNotFoundException()
    }

    companion object {
        private const val TAG = "ProviderPaths"
        private const val ANDROID_EXTERNAL_STORAGE_PREFIX =
            "content://com.android.externalstorage.documents/tree/"
        const val ANDROID_PROVIDER_AUTHORITY: String = "com.android.externalstorage.documents"

        @Volatile
        private var urisById: ConcurrentHashMap<String, Uri>? = null

        @Volatile
        private var idsByUri: ConcurrentHashMap<Uri, String>? = null

        private val permissionsByPath = ConcurrentHashMap<String, Uri>()

        /**
         * Create a mapping between a DAV path and a corresponding permission item.
         */
        @JvmStatic
        fun getPathForUri(uri: Uri): String {
            if (uri.authority != ANDROID_PROVIDER_AUTHORITY) {
                return mapUriThirdParty(uri)
            }
            var path = getNormalizedPath(uri)
            path = path.substring(0, path.length - 1)
            if (path == "primary" && uri.authority == ANDROID_PROVIDER_AUTHORITY) {
                path = if (Environment.isExternalStorageRemovable()) {
                    "SD Card"
                } else {
                    "Internal Storage"
                }
            }
            synchronized(permissionsByPath) {
                var storedUri = permissionsByPath[path]
                if (storedUri == null || storedUri == uri) {
                    permissionsByPath[path] = uri
                } else {
                    var counter = 2
                    val nameInternal = path
                    while (storedUri != null) {
                        path = "$nameInternal (${counter++})"
                        storedUri = permissionsByPath[path]
                    }
                    permissionsByPath[path] = uri
                }
            }
            return "$path/"
        }

        /**
         * Converts a permission uri into a path for the top level folder structure
         */
        @JvmStatic
        fun getNormalizedPath(uri: Uri): String {
            var path = (uri.path ?: "").replace(":", "/")
            val begin = if (!path.contains("/tree/")) 0 else "/tree/".length
            val end = if (path.lastIndexOf(':') == path.length - 1) path.length - 1 else path.length
            path = path.substring(begin, end)
            if (path.length - 1 != path.lastIndexOf('/')) {
                path = "$path/"
            }
            return path
        }

        private fun initUriMaps() {
            if (idsByUri == null) {
                synchronized(ProviderPaths::class.java) {
                    if (idsByUri == null) {
                        idsByUri = ConcurrentHashMap()
                        urisById = ConcurrentHashMap()
                    }
                }
            }
        }

        private fun mapUriThirdParty(uri: Uri): String {
            initUriMaps()
            val ids = idsByUri!!
            val uris = urisById!!
            synchronized(ids) {
                if (!ids.containsKey(uri)) {
                    val uriId = "${uri.authority} (${UUID.randomUUID()})"
                    ids[uri] = uriId
                    uris[uriId] = uri
                }
                return "${ids[uri]}/"
            }
        }

        private fun getUriThirdParty(requestUri: String): Uri? {
            var segmentEnd = requestUri.indexOf('/', 1)
            if (segmentEnd == -1 && requestUri.length >= 2) {
                segmentEnd = requestUri.length
            }
            val permissionId = requestUri.substring(1, segmentEnd)
            initUriMaps()
            val ids = idsByUri!!
            val uris = urisById!!
            synchronized(ids) {
                if (uris.containsKey(permissionId)) {
                    val uri = uris[permissionId] ?: return null
                    return if (requestUri.length >= segmentEnd + 1) {
                        uri.buildUpon().appendEncodedPath(requestUri.substring(segmentEnd + 1)).build()
                    } else {
                        uri
                    }
                }
                return null
            }
        }
    }
}
