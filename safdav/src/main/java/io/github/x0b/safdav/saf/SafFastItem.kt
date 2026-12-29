package io.github.x0b.safdav.saf

import android.net.Uri
import android.util.Log
import io.github.x0b.safdav.file.SafItem
import java.io.UnsupportedEncodingException
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class SafFastItem @JvmOverloads constructor(
    override val uri: Uri,
    override val name: String?,
    private val rawContentType: String?,
    private val lastModifiedMs: Long,
    private val size: Long,
    override val isCollection: Boolean,
    private val items: List<SafItem>? = null
) : SafItem {

    override val link: String
        get() {
            val itemName = name ?: return ""
            return try {
                var encodedName = URLEncoder.encode(itemName, "UTF-8").replace("+", "%20")
                if (isCollection) {
                    encodedName = "$encodedName/"
                }
                encodedName
            } catch (e: UnsupportedEncodingException) {
                throw RuntimeException(e)
            }
        }

    override val lastModified: String
        get() = rfc1123.get()!!.format(Date(lastModifiedMs))

    override val creationDate: String
        get() = rfc3339.get()!!.format(Date(lastModifiedMs))

    override val contentLength: String
        get() = size.toString()

    override val contentType: String
        get() = when {
            isCollection -> "inode/directory"
            rawContentType != null -> rawContentType
            else -> "application/octet-stream"
        }

    override val eTag: String
        get() = lastModified

    override val status: String
        get() = "HTTP/1.1 200 OK"

    override val length: Long
        get() = size

    override val children: List<SafItem>
        get() = if (items != null) {
            items
        } else {
            Log.e("SafFastItem", "Child queries not supported")
            ArrayList()
        }

    companion object {
        private val rfc1123 = object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue(): SimpleDateFormat =
                SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("GMT")
                }
        }

        private val rfc3339 = object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue(): SimpleDateFormat =
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
        }
    }
}
