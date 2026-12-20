package io.github.x0b.safdav

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.util.Log
import fi.iki.elonen.NanoHTTPD
import io.github.x0b.safdav.file.FileAccessError
import io.github.x0b.safdav.file.ItemAccess
import io.github.x0b.safdav.file.ItemExistsException
import io.github.x0b.safdav.file.ItemNotFoundException
import io.github.x0b.safdav.file.SafConstants
import io.github.x0b.safdav.file.SafException
import io.github.x0b.safdav.file.SafItem
import io.github.x0b.safdav.saf.DocumentsContractAccess
import io.github.x0b.safdav.saf.ProviderPaths
import io.github.x0b.safdav.saf.SafFastItem
import io.github.x0b.safdav.xml.XmlResponseSerialization
import java.nio.charset.StandardCharsets

class SafDAVServer : NanoHTTPD {
    private val itemAccess: ItemAccess<SafFastItem>
    private val respSerializer: XmlResponseSerialization
    private val paths: ProviderPaths
    private var requiredAuthHeader: String? = null

    @Deprecated("Use constructor with username and password")
    constructor(port: Int, context: Context) : super(HOSTNAME, port) {
        itemAccess = DocumentsContractAccess(context)
        paths = ProviderPaths(context)
        respSerializer = XmlResponseSerialization()
    }

    constructor(port: Int, username: String, password: String, context: Context) : super(HOSTNAME, port) {
        itemAccess = DocumentsContractAccess(context)
        paths = ProviderPaths(context)
        respSerializer = XmlResponseSerialization()
        requiredAuthHeader = "Basic " + Base64.encodeToString(
            "$username:$password".toByteArray(StandardCharsets.UTF_8),
            Base64.NO_WRAP
        )
    }

    override fun serve(session: IHTTPSession): Response? {
        if (!checkAuthorization(session)) {
            Log.e(TAG, "serve: request not (correctly) authenticated")
            return newFixedLengthResponse(Response.Status.UNAUTHORIZED, null, null)
        }
        return when (session.method) {
            // reading methods
            Method.GET, Method.HEAD -> onGet(session)
            Method.PROPFIND -> onPropFind(session)
            // writing methods
            Method.PROPPATCH -> onPropPatch(session)
            Method.MKCOL -> onMkCol(session)
            Method.COPY -> onCopy(session)
            Method.DELETE -> onDelete(session)
            Method.MOVE -> onMove(session)
            Method.PUT -> onPut(session)
            // NanoHttpd will serve 501
            else -> notImplementedResponse(session, "serve")
        }
    }

    private fun checkAuthorization(session: IHTTPSession): Boolean {
        val required = requiredAuthHeader ?: return true
        val suppliedAuthHeader = session.headers["authorization"]
        return required == suppliedAuthHeader
    }

    private fun badRequest(signature: String): Response {
        Log.d(TAG, "$signature: 400 Bad Request")
        return newFixedLengthResponse(
            Response.Status.BAD_REQUEST,
            "text/html",
            "<!doctype html><html><body><h1>BAD REQEST</h1></body></html>"
        )
    }

    private fun notFound(signature: String): Response {
        Log.d(TAG, "$signature: 404 Not Found")
        return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Not Found")
    }

    private fun forbidden(signature: String): Response {
        Log.d(TAG, "$signature: 403 Forbidden")
        return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "Forbidden")
    }

    private fun notAllowed(signature: String): Response {
        Log.d(TAG, "$signature: 405 Not Allowed")
        return newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, null, null)
    }

    private fun preconditionFailed(signature: String): Response {
        Log.d(TAG, "$signature: 412 Precondition Failed")
        return newFixedLengthResponse(Response.Status.PRECONDITION_FAILED, null, null)
    }

    private fun okXml(message: String, signature: String): Response {
        Log.d(TAG, "$signature: 200 Ok")
        return newFixedLengthResponse(Response.Status.OK, "text/xml", message)
    }

    private fun created(signature: String): Response {
        Log.d(TAG, "$signature: 201 Created")
        return newFixedLengthResponse(Response.Status.CREATED, null, null)
    }

    private fun noContent(signature: String): Response {
        Log.d(TAG, "$signature: 204 No Content")
        return newFixedLengthResponse(Response.Status.NO_CONTENT, null, null)
    }

    private fun internalError(signature: String): Response {
        Log.d(TAG, "$signature: 500 Internal Server Error")
        return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Internal Error")
    }

    private fun notImplementedResponse(session: IHTTPSession, signature: String): Response {
        Log.e(
            TAG,
            "$signature: Request { method ${session.method}, uri: ${session.uri}, headers: ${session.headers}"
        )
        Log.e(TAG, "$signature: not implemented", Exception("Stack Trace"))
        return newFixedLengthResponse(Response.Status.NOT_IMPLEMENTED, "text/plain", "Not Implemented")
    }

    protected fun onGet(session: IHTTPSession): Response {
        val requestUri = session.uri
        val uri = try {
            paths.getUriByMappedPath(requestUri)
        } catch (e: ItemNotFoundException) {
            return notFound("onGet")
        } catch (e: IllegalArgumentException) {
            return badRequest("onGet")
        }
        val file = try {
            itemAccess.readMeta(uri)
        } catch (e: ItemNotFoundException) {
            return notFound("onGet")
        } catch (e: SafException) {
            return internalError("onGet")
        }
        if (session.method == Method.HEAD) {
            return newFixedLengthResponse(Response.Status.OK, file.contentType, "").apply {
                addHeader("Content-Length", file.length.toString())
            }
        }
        val stream = itemAccess.readFile(file)
        return if (stream != null) {
            newFixedLengthResponse(Response.Status.OK, file.contentType, stream, file.length)
        } else {
            badRequest("onGet")
        }
    }

    protected fun onPropFind(session: IHTTPSession): Response {
        val hDepth = session.headers["depth"]
        val depth = try {
            hDepth?.toInt() ?: throw NumberFormatException("Missing depth header")
        } catch (e: NumberFormatException) {
            Log.w(TAG, "Invalid depth header, assuming `1´")
            1
        }
        // Kept for compatibility with original depth parsing behavior
        @Suppress("UNUSED_VARIABLE")
        val unusedDepth = depth

        val path = session.uri
        Log.d(TAG, "onPropFind: PROPFIND $path")

        val directory: SafItem = if (path == "/") {
            paths.getSafRootDirectory()
        } else {
            try {
                val uri = paths.getUriByMappedPath(path)
                itemAccess.readMeta(uri)
            } catch (e: ItemNotFoundException) {
                return notFound("onPropFind")
            } catch (e: FileAccessError) {
                return internalError("onPropFind")
            }
        }
        var requestUri = session.uri
        if (!requestUri.contains(SafConstants.SAF_REMOTE_URL)) {
            requestUri = SafConstants.SAF_REMOTE_URL + requestUri.removePrefix("/")
        }

        val responseXml = respSerializer.propFindSerialize(directory, requestUri, depth)
        return okXml(responseXml, "onPropFind")
    }

    protected fun onPropPatch(session: IHTTPSession): Response? =
        notImplementedResponse(session, "onPropPatch")

    protected fun onMkCol(session: IHTTPSession): Response {
        val path = session.uri
        Log.d(TAG, "onMkCol: MKCOL $path")
        val uri = try {
            paths.getUriByMappedPath(path)
        } catch (e: ItemNotFoundException) {
            return forbidden("onMkCol")
        }
        try {
            itemAccess.createDirectory(uri)
        } catch (e: ItemNotFoundException) {
            return notFound("onMkCol")
        } catch (e: ItemExistsException) {
            return notAllowed("onMkCol")
        } catch (e: SecurityException) {
            return forbidden("onMkCol")
        } catch (e: IllegalStateException) {
            return forbidden("onMkCol")
        }
        return created("onMkCol")
    }

    protected fun onDelete(session: IHTTPSession): Response {
        val path = session.uri
        Log.d(TAG, "onDelete: DELETE $path")
        val uri = try {
            paths.getUriByMappedPath(path)
        } catch (e: ItemNotFoundException) {
            return forbidden("onDelete")
        }
        try {
            itemAccess.deleteItem(uri)
        } catch (e: FileAccessError) {
            return internalError("onDelete")
        } catch (e: ItemNotFoundException) {
            return notFound("onDelete")
        }
        return noContent("onDelete")
    }

    protected fun onPut(session: IHTTPSession): Response {
        val path = session.uri
        var mime = session.headers["content-type"]
        val lengthValue = session.headers["content-length"]
        Log.d(TAG, "onPut: PUT $path; $mime; $lengthValue byte")
        val inputStream = session.inputStream
        val length = try {
            lengthValue?.toLong() ?: throw NumberFormatException("Missing content-length")
        } catch (e: NumberFormatException) {
            return badRequest("onPut")
        }
        if (mime == null) {
            mime = "application/octet-stream"
        }

        val uri = try {
            paths.getUriByMappedPath(path)
        } catch (e: ItemNotFoundException) {
            return forbidden("onPut")
        }

        var item: SafItem
        try {
            val name = path.substring(path.lastIndexOf('/') + 1)
            try {
                item = itemAccess.readMeta(uri)
                itemAccess.writeFile(uri, inputStream, length)
                val updated = itemAccess.readMeta(uri)
                val etag = "\"${updated.eTag}\""
                return noContent("onPut").apply { addHeader("etag", etag) }
            } catch (e: ItemNotFoundException) {
                item = itemAccess.createFile(uri, name, mime, inputStream, length)
                val etag = "\"${item.eTag}\""
                return created("onPut").apply { addHeader("etag", etag) }
            }
        } catch (e: SafException) {
            return internalError("onPut")
        }
    }

    protected fun onCopy(session: IHTTPSession): Response? =
        notImplementedResponse(session, "onCopy")

    protected fun onMove(session: IHTTPSession): Response {
        val path = session.uri
        val src = try {
            paths.getUriByMappedPath(path)
        } catch (e: ItemNotFoundException) {
            return notFound("onMove")
        } catch (e: IllegalArgumentException) {
            return badRequest("onMove")
        }
        val noOverwrite = session.headers["overwrite"] == "F"
        val destination = session.headers["destination"] ?: return badRequest("onMove")
        val dstPath = Uri.parse(destination).path ?: return badRequest("onMove")
        val dst = try {
            paths.getUriByMappedPath(dstPath)
        } catch (e: ItemNotFoundException) {
            return forbidden("onMove")
        } catch (e: IllegalArgumentException) {
            return badRequest("onMove")
        }

        val exists = try {
            itemAccess.readMeta(dst)
            true
        } catch (e: ItemNotFoundException) {
            false
        } catch (e: SafException) {
            return internalError("onMove")
        }
        if (noOverwrite && exists) {
            return preconditionFailed("onMove")
        }

        try {
            if (exists) {
                itemAccess.deleteItem(dst)
            }
            itemAccess.moveItem(src, dst)
        } catch (e: ItemNotFoundException) {
            return notFound("onMove")
        } catch (e: SafException) {
            return internalError("onMove")
        }

        return if (exists) {
            noContent("onMove")
        } else {
            created("onMove")
        }
    }

    companion object {
        private const val TAG = "SafDAVServer"
        private const val HOSTNAME = "localhost"
    }
}
