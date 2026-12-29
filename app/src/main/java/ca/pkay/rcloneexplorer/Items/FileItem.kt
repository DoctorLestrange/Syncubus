package ca.pkay.rcloneexplorer.Items

import android.os.Parcel
import android.os.Parcelable
import android.text.format.DateUtils
import android.webkit.MimeTypeMap
import io.github.x0b.rfc3339parser.Rfc3339Parser
import io.github.x0b.rfc3339parser.Rfc3339Strict
import java.text.DateFormat
import java.util.Locale
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class FileItem : Parcelable {
    val remote: RemoteItem?
    private val rawPath: String
    val name: String
    val size: Long
    val modTime: Long
    val mimeType: String?
    val isDir: Boolean
    private val startAtRoot: Boolean

    private var _humanReadableSize: String? = null
    val humanReadableSize: String
        get() = _humanReadableSize ?: sizeToHumanReadable(size).also { _humanReadableSize = it }

    private var _humanReadableModTime: String? = null
    val humanReadableModTime: String
        get() = _humanReadableModTime ?: modTimeToHumanReadable(modTime).also { _humanReadableModTime = it }

    private var _formattedModTime: String? = null
    val formattedModTime: String
        get() = _formattedModTime
            ?: (if (modTime < 1L) "" else DateFormat.getDateTimeInstance().format(modTime)).also {
                _formattedModTime = it
            }

    constructor(
        remote: RemoteItem?,
        path: String,
        name: String,
        size: Long,
        modTime: String?,
        mimeType: String?,
        isDir: Boolean,
        startAtRoot: Boolean
    ) {
        this.remote = remote
        this.rawPath = path
        this.name = name
        this.size = size
        this.modTime = try {
            if (!modTime.isNullOrEmpty()) {
                rfc3339Parser.parseCalendar(modTime).timeInMillis
            } else {
                -1L
            }
        } catch (e: Exception) {
            -1L
        }
        this.mimeType = if (isDir) mimeType else getMimeType(mimeType, path)
        this.isDir = isDir
        this.startAtRoot = startAtRoot
    }

    private constructor(
        remote: RemoteItem?,
        rawPath: String,
        name: String,
        size: Long,
        humanReadableSize: String?,
        modTime: Long,
        humanReadableModTime: String?,
        formattedModTime: String?,
        mimeType: String?,
        isDir: Boolean,
        startAtRoot: Boolean
    ) {
        this.remote = remote
        this.rawPath = rawPath
        this.name = name
        this.size = size
        this._humanReadableSize = humanReadableSize
        this.modTime = modTime
        this._humanReadableModTime = humanReadableModTime
        this._formattedModTime = formattedModTime
        this.mimeType = mimeType
        this.isDir = isDir
        this.startAtRoot = startAtRoot
    }

    fun renamed(newPath: String, newName: String): FileItem = FileItem(
        remote = remote,
        rawPath = newPath,
        name = newName,
        size = size,
        humanReadableSize = _humanReadableSize,
        modTime = modTime,
        humanReadableModTime = _humanReadableModTime,
        formattedModTime = _formattedModTime,
        mimeType = if (isDir) mimeType else (getMimeType(null, newPath) ?: mimeType),
        isDir = isDir,
        startAtRoot = startAtRoot
    )

    protected constructor(parcel: Parcel) {
        @Suppress("DEPRECATION")
        remote = parcel.readParcelable(RemoteItem::class.java.classLoader)
        rawPath = parcel.readString() ?: ""
        name = parcel.readString() ?: ""
        size = parcel.readLong()
        _humanReadableSize = parcel.readString()?.ifEmpty { null }
        modTime = parcel.readLong()
        _humanReadableModTime = parcel.readString()?.ifEmpty { null }
        _formattedModTime = parcel.readString()?.ifEmpty { null }
        mimeType = parcel.readString()
        isDir = parcel.readByte().toInt() != 0
        startAtRoot = parcel.readByte().toInt() != 0
    }

    val path: String
        get() = if (startAtRoot && !rawPath.startsWith("/")) "/$rawPath" else rawPath

    val isStartAtRoot: Boolean
        get() = startAtRoot

    private fun sizeToHumanReadable(size: Long): String {
        if (size < 0) return ""
        val unit = 1000
        if (size < unit) return "$size B"
        var exp = (ln(size.toDouble()) / ln(unit.toDouble())).toInt()
        val prefixes = "kMGTPE"
        exp = max(1, min(exp, prefixes.length))
        val pre = prefixes[exp - 1]
        return String.format(Locale.US, "%.1f %sB", size / unit.toDouble().pow(exp.toDouble()), pre)
    }

    private fun modTimeToHumanReadable(modTime: Long): String {
        if (modTime < 1L) return ""
        val now = System.currentTimeMillis()
        val humanReadable = DateUtils.getRelativeTimeSpanString(modTime, now, DateUtils.MINUTE_IN_MILLIS).toString()
        return if (humanReadable.startsWith("In") || humanReadable.startsWith("0")) {
            "Now"
        } else {
            humanReadable
        }
    }

    override fun equals(other: Any?): Boolean =
        other is FileItem && other.remote == remote && other.path == path && other.name == name

    override fun hashCode(): Int {
        var result = remote?.hashCode() ?: 0
        result = 31 * result + path.hashCode()
        result = 31 * result + name.hashCode()
        return result
    }

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeParcelable(remote, 0)
        dest.writeString(rawPath)
        dest.writeString(name)
        dest.writeLong(size)
        dest.writeString(_humanReadableSize ?: "")
        dest.writeLong(modTime)
        dest.writeString(_humanReadableModTime ?: "")
        dest.writeString(_formattedModTime ?: "")
        dest.writeString(mimeType)
        dest.writeByte(if (isDir) 1 else 0)
        dest.writeByte(if (startAtRoot) 1 else 0)
    }

    companion object {
        private val rfc3339Parser: Rfc3339Parser = Rfc3339Strict()

        @JvmField
        val CREATOR: Parcelable.Creator<FileItem> = object : Parcelable.Creator<FileItem> {
            override fun createFromParcel(parcel: Parcel): FileItem = FileItem(parcel)
            override fun newArray(size: Int): Array<FileItem?> = arrayOfNulls(size)
        }

        @JvmStatic
        fun fromStoredMetadata(
            remote: RemoteItem?,
            rawPath: String,
            name: String,
            size: Long,
            modTimeMs: Long,
            mimeType: String?,
            isDir: Boolean,
            startAtRoot: Boolean
        ): FileItem = FileItem(
            remote = remote,
            rawPath = rawPath,
            name = name,
            size = size,
            humanReadableSize = null,
            modTime = modTimeMs,
            humanReadableModTime = null,
            formattedModTime = null,
            mimeType = if (isDir) mimeType else getMimeType(mimeType, rawPath),
            isDir = isDir,
            startAtRoot = startAtRoot
        )

        @JvmStatic
        fun getMimeType(mimeType: String?, path: String?): String? {
            var resolved = mimeType
            if ((resolved.isNullOrEmpty() || resolved == "application/octet-stream") && path != null) {
                val queryIdx = path.indexOf('?')
                val fragIdx = path.indexOf('#')
                val cutIdx = when {
                    queryIdx >= 0 && fragIdx >= 0 -> min(queryIdx, fragIdx)
                    queryIdx >= 0 -> queryIdx
                    fragIdx >= 0 -> fragIdx
                    else -> path.length
                }
                val cleanPath = path.substring(0, cutIdx)
                val dot = cleanPath.lastIndexOf('.')
                val lastSlash = cleanPath.lastIndexOf('/')
                if (dot > lastSlash && dot < cleanPath.length - 1) {
                    var extension = cleanPath.substring(dot + 1)
                    if (extension.isEmpty()) {
                        extension = MimeTypeMap.getFileExtensionFromUrl(cleanPath)
                    }
                    if (!extension.isNullOrEmpty()) {
                        val mimeQueryResult = MimeTypeMap.getSingleton()
                            .getMimeTypeFromExtension(extension.lowercase(Locale.ROOT))
                        if (mimeQueryResult != null) {
                            resolved = mimeQueryResult
                        }
                    }
                }
            }
            return resolved
        }
    }
}
