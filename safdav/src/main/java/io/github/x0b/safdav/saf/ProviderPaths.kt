package io.github.x0b.safdav.saf

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.util.Log
import io.github.x0b.safdav.file.ItemNotFoundException
import io.github.x0b.safdav.file.SafItem
import java.security.MessageDigest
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
        val lowerUri = requestUri.lowercase()
        if (requestUri.contains('\u0000') || requestUri.contains('\\') || requestUri.contains("//") ||
            requestUri.any { it.code < 0x20 || it.code == 0x7F } ||
            lowerUri.contains("/document/") || lowerUri.contains("/tree/") ||
            lowerUri.contains("%252e") || lowerUri.contains("%252f") || lowerUri.contains("%255c")
        ) {
            throw IllegalArgumentException("Disallowed path characters or segments")
        }
        val segments = requestUri.split('/').filter { it.isNotEmpty() }
        if (segments.any { it == ".." || it == "." }) {
            throw IllegalArgumentException("Path traversal segments are not allowed: $requestUri")
        }
        // Lazily populate caches from persistedUriPermissions on cache miss (e.g. cold restart).
        val firstSegment = segments.firstOrNull() ?: throw IllegalArgumentException("Empty path: $requestUri")
        if (!permissionsByPath.containsKey(firstSegment)) {
            val permissions = context.contentResolver.persistedUriPermissions
            for (perm in permissions) {
                getPathForUri(perm.uri)
            }
        }
        val thirdParty = getUriThirdParty(requestUri)
        if (thirdParty != null) {
            return thirdParty
        }

        val path = firstSegment
        val idx = requestUri.indexOf('/', 1)
        val pathExtra = if (idx != -1 && idx < requestUri.length - 1) {
            requestUri.substring(idx)
        } else {
            ""
        }

        val storedUri = permissionsByPath[path]
        if (storedUri != null) {
            val basePath = storedUri.path ?: ""
            val joinedExtra = if (basePath.endsWith(":") && pathExtra.startsWith("/")) {
                pathExtra.substring(1)
            } else {
                pathExtra
            }
            return Uri.Builder()
                .scheme("content")
                .authority(storedUri.authority)
                .path(basePath + joinedExtra)
                .build()
        }

        if ((context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            Log.v(TAG, "Rewriting URI: $requestUri")
        }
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
            val permissionPath = Uri.decode(permission.uri.toString())
            if (
                pathPrefix == permissionPath ||
                pathPrefix.startsWith("$permissionPath/") ||
                (permissionPath.endsWith(":") && pathPrefix.startsWith(permissionPath))
            ) {
                if ((context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                    Log.v(TAG, "Rewrote URI to $pathPrefix")
                }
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
        private val pathsByPermission = ConcurrentHashMap<Uri, String>()

        /**
         * Create a mapping between a DAV path and a corresponding permission item.
         */
        @JvmStatic
        fun getPathForUri(uri: Uri): String {
            if (uri.authority != ANDROID_PROVIDER_AUTHORITY) {
                return mapUriThirdParty(uri)
            }
            synchronized(permissionsByPath) {
                pathsByPermission[uri]?.let { return "$it/" }
                var path = getNormalizedPath(uri)
                path = path.substring(0, path.length - 1).replace("/", "_")
                if (path == "primary" && uri.authority == ANDROID_PROVIDER_AUTHORITY) {
                    path = if (Environment.isExternalStorageRemovable()) {
                        "SD Card"
                    } else {
                        "Internal Storage"
                    }
                }
                var storedUri = permissionsByPath[path]
                if (storedUri == null || storedUri == uri) {
                    permissionsByPath[path] = uri
                    pathsByPermission[uri] = path
                } else {
                    var counter = 2
                    val nameInternal = path
                    while (storedUri != null) {
                        path = "$nameInternal (${counter++})"
                        storedUri = permissionsByPath[path]
                    }
                    permissionsByPath[path] = uri
                    pathsByPermission[uri] = path
                }
                return "$path/"
            }
        }

        /**
         * Converts a permission uri into a path for the top level folder structure
         */
        @JvmStatic
        fun getNormalizedPath(uri: Uri): String {
            var path = uri.path ?: ""
            if (path.endsWith(":")) {
                path = path.substring(0, path.length - 1)
            }
            if (path.startsWith("/tree/")) {
                path = path.substring("/tree/".length)
            }
            path = path.replace(":", "/")
            if (path.isEmpty() || path[path.length - 1] != '/') {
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

        private fun deterministicIdForUri(uri: Uri): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(uri.toString().toByteArray(Charsets.UTF_8))
            val shortHex = digest.take(6).joinToString("") { "%02x".format(it) }
            return "${uri.authority} ($shortHex)"
        }

        private fun mapUriThirdParty(uri: Uri): String {
            initUriMaps()
            val ids = idsByUri!!
            val uris = urisById!!
            synchronized(ids) {
                if (!ids.containsKey(uri)) {
                    val uriId = deterministicIdForUri(uri)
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
                    if (segmentEnd + 1 < requestUri.length) {
                        val builder = uri.buildUpon()
                        requestUri.substring(segmentEnd + 1)
                            .split('/')
                            .filter { it.isNotEmpty() }
                            .forEach { builder.appendPath(it) }
                        return builder.build()
                    }
                    return uri
                }
                return null
            }
        }
    }
}
