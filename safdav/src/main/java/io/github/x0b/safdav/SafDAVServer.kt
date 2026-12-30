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
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID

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
        val suppliedAuthHeader = session.headers["authorization"] ?: return false
        return java.security.MessageDigest.isEqual(
            required.toByteArray(Charsets.UTF_8),
            suppliedAuthHeader.toByteArray(Charsets.UTF_8)
        )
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
        val redactedHeaders = session.headers.mapValues { (k, v) ->
            if (k.equals("authorization", ignoreCase = true)) "<redacted>" else v
        }
        Log.e(
            TAG,
            "$signature: Request { method ${session.method}, uri: ${session.uri}, headers: $redactedHeaders"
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
        } catch (e: IllegalArgumentException) {
            return badRequest("onGet")
        } catch (e: SafException) {
            return internalError("onGet")
        }
        if (file.isCollection) {
            return forbidden("onGet")
        }
        if (session.method == Method.HEAD) {
            return newFixedLengthResponse(Response.Status.OK, file.contentType, "").apply {
                if (file.length >= 0L) {
                    addHeader("Content-Length", file.length.toString())
                }
            }
        }
        val stream = try {
            itemAccess.readFile(file)
        } catch (e: ItemNotFoundException) {
            return notFound("onGet")
        } catch (e: SafException) {
            return internalError("onGet")
        }
        return if (stream != null) {
            if (file.length < 0L) {
                newChunkedResponse(Response.Status.OK, file.contentType, stream)
            } else {
                newFixedLengthResponse(Response.Status.OK, file.contentType, stream, file.length)
            }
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
                itemAccess.readMeta(uri, includeChildren = depth >= 1)
            } catch (e: ItemNotFoundException) {
                return notFound("onPropFind")
            } catch (e: IllegalArgumentException) {
                return badRequest("onPropFind")
            } catch (e: SafException) {
                return internalError("onPropFind")
            }
        }
        val encodedPath = percentEncodePath(session.uri)
        val requestUri = if (!encodedPath.contains(SafConstants.SAF_REMOTE_URL)) {
            SafConstants.SAF_REMOTE_URL + encodedPath.removePrefix("/")
        } else {
            encodedPath
        }

        val responseXml = respSerializer.propFindSerialize(directory, requestUri, depth)
        return okXml(responseXml, "onPropFind")
    }

    private fun percentEncodePath(rawPath: String): String {
        val trailingSlash = rawPath.endsWith("/") && rawPath.length > 1
        val segments = rawPath.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return "/"
        val encoded = segments.joinToString("/") { seg ->
            URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
        }
        return if (trailingSlash) "/$encoded/" else "/$encoded"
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
        } catch (e: IllegalArgumentException) {
            return badRequest("onMkCol")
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
        } catch (e: SafException) {
            return internalError("onMkCol")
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
        } catch (e: IllegalArgumentException) {
            return badRequest("onDelete")
        }
        try {
            itemAccess.deleteItem(uri)
        } catch (e: ItemNotFoundException) {
            return notFound("onDelete")
        } catch (e: SafException) {
            return internalError("onDelete")
        }
        return noContent("onDelete")
    }

    protected fun onPut(session: IHTTPSession): Response {
        val path = session.uri
        val rawMime = session.headers["content-type"]
        val mime = rawMime?.substringBefore(';')?.trim()?.takeIf { it.isNotEmpty() }
            ?: "application/octet-stream"
        val lengthValue = session.headers["content-length"]
        val isChunked = session.headers["transfer-encoding"]?.equals("chunked", ignoreCase = true) == true
        Log.d(TAG, "onPut: PUT $path; $mime; $lengthValue byte (chunked=$isChunked)")
        val rawInputStream = session.inputStream
        val inputStream = if (isChunked) ChunkedTransferInputStream(rawInputStream) else rawInputStream
        val length = when {
            lengthValue != null -> lengthValue.toLongOrNull()?.takeIf { it >= 0L } ?: return badRequest("onPut")
            isChunked -> -1L
            else -> return badRequest("onPut")
        }

        val uri = try {
            paths.getUriByMappedPath(path)
        } catch (e: ItemNotFoundException) {
            return forbidden("onPut")
        } catch (e: IllegalArgumentException) {
            return badRequest("onPut")
        }

        return try {
            val name = path.substring(path.lastIndexOf('/') + 1)
            val existingMeta = try {
                itemAccess.readMeta(uri)
            } catch (_: ItemNotFoundException) {
                null
            }
            if (existingMeta != null) {
                if (existingMeta.isCollection) {
                    return notAllowed("onPut")
                }
                itemAccess.writeFile(uri, inputStream, length)
                val updated = itemAccess.readMeta(uri)
                val etag = "\"${updated.eTag}\""
                noContent("onPut").apply { addHeader("etag", etag) }
            } else {
                val createdItem = itemAccess.createFile(uri, name, mime, inputStream, length)
                val etag = "\"${createdItem.eTag}\""
                created("onPut").apply { addHeader("etag", etag) }
            }
        } catch (e: ItemNotFoundException) {
            notFound("onPut")
        } catch (e: IllegalArgumentException) {
            badRequest("onPut")
        } catch (e: SafException) {
            internalError("onPut")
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

        if (src == dst) {
            return noContent("onMove")
        }
        val srcPrefix = path.trimEnd('/') + "/"
        if (dstPath.trimEnd('/').startsWith(srcPrefix)) {
            return forbidden("onMove")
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

        var backupUri: Uri? = null
        var moved = false
        try {
            if (exists) {
                // Move existing destination aside first so a failed moveItem never destroys dst.
                val backupName = ".syncubus_move_bak_${UUID.randomUUID()}"
                val normDst = dstPath.trimEnd('/')
                val dstParent = normDst.substringBeforeLast('/', "")
                val backupPath = if (dstParent.isEmpty()) "/$backupName" else "$dstParent/$backupName"
                val candidateBackup = paths.getUriByMappedPath(backupPath)
                itemAccess.moveItem(dst, candidateBackup)
                backupUri = candidateBackup
            }
            itemAccess.moveItem(src, dst)
            moved = true
            backupUri?.let {
                try {
                    itemAccess.deleteItem(it)
                } catch (delErr: Exception) {
                    Log.w(TAG, "onMove: failed deleting temporary backup", delErr)
                }
            }
        } catch (e: ItemNotFoundException) {
            return notFound("onMove")
        } catch (e: SecurityException) {
            return forbidden("onMove")
        } catch (e: UnsupportedOperationException) {
            return notAllowed("onMove")
        } catch (e: IllegalArgumentException) {
            return badRequest("onMove")
        } catch (e: SafException) {
            return internalError("onMove")
        } finally {
            if (!moved) {
                backupUri?.let { try { itemAccess.moveItem(it, dst) } catch (_: Exception) {} }
            }
        }

        return if (exists) {
            noContent("onMove")
        } else {
            created("onMove")
        }
    }

    private class ChunkedTransferInputStream(
        private val source: java.io.InputStream
    ) : java.io.InputStream() {
        private var remaining = 0L
        private var eof = false

        private fun readAsciiLine(): String {
            val sb = StringBuilder()
            while (true) {
                val b = source.read()
                if (b == -1) throw java.io.EOFException("Unexpected EOF in chunked body")
                if (b == '\n'.code) break
                if (b != '\r'.code) {
                    if (sb.length > 8192) throw java.io.IOException("Chunk header line too long")
                    sb.append(b.toChar())
                }
            }
            return sb.toString()
        }

        private fun nextChunk(): Boolean {
            if (eof) return false
            val line = readAsciiLine().substringBefore(';').trim()
            val size = line.toLongOrNull(16)
                ?: throw java.io.IOException("Invalid chunk size: $line")
            if (size < 0L) throw java.io.IOException("Negative chunk size: $size")
            if (size == 0L) {
                eof = true
                // Consume optional trailer lines until empty line
                while (readAsciiLine().isNotEmpty()) {
                }
                return false
            }
            remaining = size
            return true
        }

        override fun read(): Int {
            val single = ByteArray(1)
            val n = read(single, 0, 1)
            return if (n <= 0) -1 else single[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (eof) return -1
            if (remaining == 0L && !nextChunk()) return -1
            val toRead = minOf(len.toLong(), remaining).toInt()
            val n = source.read(b, off, toRead)
            if (n == -1) throw java.io.EOFException("Unexpected EOF in chunk payload")
            remaining -= n
            if (remaining == 0L) {
                readAsciiLine()
            }
            return n
        }
    }

    companion object {
        private const val TAG = "SafDAVServer"
        private const val HOSTNAME = "127.0.0.1"
    }
}
