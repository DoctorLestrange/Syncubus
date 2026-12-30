package io.github.x0b.safdav.xml

import android.util.Log
import android.util.TimingLogger
import io.github.x0b.safdav.file.SafItem

/**
 * Serializes folder/file metadata into WebDAV XML files
 */
class XmlResponseSerialization {

    /**
     * Serializes a directory-like document file. Supports depth=0 and depth=1.
     */
    @JvmOverloads
    fun propFindSerialize(item: SafItem, baseUrl: String, depth: Int = 1): String {
        val logger = TimingLogger(TAG, "propSerializer")
        var resolvedBaseUrl = baseUrl
        val clampedDepth = depth.coerceIn(0, 1)
        val rootChildren = if (clampedDepth >= 1 && item.isCollection) item.children else emptyList()
        val estimatedSize = if (rootChildren.isNotEmpty()) {
            256 + rootChildren.size * 512
        } else {
            512
        }
        val b = StringBuilder(estimatedSize)
        b.append("<?xml version=\"1.0\" encoding=\"utf-8\"?><D:multistatus xmlns:D=\"DAV:\">")
        logger.addSplit("onBeforeWriteCollection")
        if (item.isCollection && !resolvedBaseUrl.endsWith("/")) {
            Log.w(TAG, "Base Url was: $resolvedBaseUrl, appended '/'")
            resolvedBaseUrl += "/"
        }
        writeResponseElement(b, item, clampedDepth, resolvedBaseUrl, isRoot = true, logger = logger, preloadedChildren = rootChildren)
        logger.addSplit("onAfterWriteCollection")
        b.append("</D:multistatus>")
        logger.dumpToLog()
        return b.toString()
    }

    private fun writeResponseElement(
        sb: StringBuilder,
        child: SafItem,
        depth: Int,
        baseUrl: String,
        isRoot: Boolean,
        logger: TimingLogger,
        preloadedChildren: List<SafItem>? = null
    ) {
        if (child.isCollection) {
            writeCollection(sb, child, depth, baseUrl, isRoot, logger, preloadedChildren)
        } else {
            writeElement(sb, child, baseUrl, isRoot, logger)
        }
    }

    private fun writeCollection(
        sb: StringBuilder,
        child: SafItem,
        depth: Int,
        baseUrl: String,
        isRoot: Boolean,
        logger: TimingLogger,
        preloadedChildren: List<SafItem>? = null
    ) {
        logger.addSplit("writing collection")
        sb.append("<D:response><D:href>")
            .append(xmlEscape(baseUrl))
            .append(if (isRoot) "" else xmlEscape(child.link))
            .append("</D:href><D:propstat><D:status>")
            .append(child.status)
            .append("</D:status><D:prop><D:getcontenttype/><D:getlastmodified>")
            .append(child.lastModified)
            .append("</D:getlastmodified><D:lockdiscovery/><D:ishidden>0</D:ishidden>")
            .append("<D:getetag/><D:displayname>")
            .append(xmlEscape(child.name))
            .append("</D:displayname><D:getcontentlanguage/><D:getcontentlength>")
            .append(child.contentLength)
            .append("</D:getcontentlength><D:iscollection>1</D:iscollection><D:creationdate>")
            .append(child.creationDate)
            .append("</D:creationdate><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat></D:response>")
        if (depth >= 1 && child.isCollection) {
            logger.addSplit("writing child")
            val childrenToWrite = preloadedChildren ?: child.children
            for (grandChild in childrenToWrite) {
                writeResponseElement(sb, grandChild, depth - 1, baseUrl, isRoot = false, logger = logger)
            }
        }
    }

    private fun writeElement(
        sb: StringBuilder,
        child: SafItem,
        baseUrl: String,
        isRoot: Boolean,
        logger: TimingLogger
    ) {
        logger.addSplit("start:child")
        sb.append("<D:response><D:href>")
            .append(xmlEscape(baseUrl))
            .append(if (isRoot) "" else xmlEscape(child.link))
            .append("</D:href><D:propstat><D:status>")
            .append(child.status)
            .append("</D:status><D:prop><D:getcontenttype>")
            .append(xmlEscape(child.contentType))
            .append("</D:getcontenttype><D:getlastmodified>")
            .append(child.lastModified)
            .append("</D:getlastmodified><D:lockdiscovery/><D:ishidden>0</D:ishidden><D:getetag>")
            .append(xmlEscape(child.eTag))
            .append("</D:getetag><D:displayname>")
            .append(xmlEscape(child.name))
            .append("</D:displayname><D:getcontentlanguage/><D:getcontentlength>")
            .append(child.contentLength)
            .append("</D:getcontentlength><D:iscollection>0</D:iscollection><D:creationdate>")
            .append(child.creationDate)
            .append("</D:creationdate><D:resourcetype/></D:prop></D:propstat></D:response>")
        logger.addSplit("end:child")
    }

    private fun xmlEscape(input: String?): String {
        if (input == null) return ""
        val escaped = StringBuilder(input.length)
        for (ch in input) {
            val code = ch.code
            // Strip illegal XML 1.0 control characters so crafted filenames cannot break PROPFIND.
            if (code in 0x00..0x08 || code == 0x0B || code == 0x0C || code in 0x0E..0x1F) {
                continue
            }
            when (ch) {
                '"' -> escaped.append("&quot;")
                '\'' -> escaped.append("&apos;")
                '<' -> escaped.append("&lt;")
                '>' -> escaped.append("&gt;")
                '&' -> escaped.append("&amp;")
                else -> escaped.append(ch)
            }
        }
        return escaped.toString()
    }

    companion object {
        private const val TAG = "XmlResponseSerializatn"
    }
}
