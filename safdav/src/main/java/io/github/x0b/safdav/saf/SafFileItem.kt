package io.github.x0b.safdav.saf

import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import io.github.x0b.safdav.file.SafItem
import java.io.UnsupportedEncodingException
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class SafFileItem : SafItem {
    internal lateinit var file: DocumentFile
    private val rfc1123: SimpleDateFormat =
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
        }
    private val rfc3339: SimpleDateFormat =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.getDefault()).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

    constructor(file: DocumentFile) {
        this.file = file
    }

    protected constructor()

    val isValid: Boolean
        get() = file.exists()

    override val link: String
        get() {
            val fileName = file.name ?: return ""
            return try {
                val encoded = URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")
                if (isCollection) "$encoded/" else encoded
            } catch (e: UnsupportedEncodingException) {
                throw RuntimeException(e)
            }
        }

    override val lastModified: String
        get() = rfc1123.format(Date(file.lastModified()))

    override val creationDate: String
        get() = rfc3339.format(Date(file.lastModified()))

    override val contentLength: String
        get() = if (!file.isFile) "-1" else file.length().toString()

    val rawLength: Long
        get() = file.length()

    override val name: String?
        get() = file.name

    override val contentType: String
        get() = file.type ?: if (file.isDirectory) "httpd/unix-directory" else "file/octet-stream"

    override val isCollection: Boolean
        get() = file.isDirectory

    override val eTag: String
        get() = file.lastModified().toString()

    override val status: String
        get() = if (file.exists()) "HTTP/1.1 200 OK" else "HTTP/1.1 404 Not Found"

    override val length: Long
        get() = file.length()

    override val children: List<SafFileItem>
        get() = file.listFiles().map { SafFileItem(it) }

    override val uri: Uri
        get() = file.uri

    val parent: SafFileItem?
        get() = file.parentFile?.let { SafFileItem(it) }
}
