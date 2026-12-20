package ca.pkay.rcloneexplorer.Items

import android.content.Context
import android.os.Parcel
import android.os.Parcelable
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.R
import io.github.x0b.safdav.file.SafConstants
import java.util.Objects

class RemoteItem : Comparable<RemoteItem>, Parcelable {
    val name: String

    @Deprecated("Use typeReadable")
    var type: Int
        private set

    var typeReadable: String
        private set

    var isCrypt: Boolean = false
        private set

    var isAlias: Boolean = false
        private set

    var isPathAlias: Boolean = false
        private set

    var isCache: Boolean = false
        private set

    var isPinned: Boolean = false
        private set

    var isDrawerPinned: Boolean = false
        private set

    private var _displayName: String? = null

    constructor(name: String, type: String) {
        this.name = name
        this.typeReadable = type
        this.type = getTypeFromString(type)
    }

    @Deprecated("Use constructor with String type")
    constructor(name: String, type: Int, typeReadable: String) {
        this.name = name
        this.typeReadable = typeReadable
        this.type = type
    }

    private constructor(parcel: Parcel) {
        name = parcel.readString() ?: ""
        _displayName = parcel.readString()
        type = parcel.readInt()
        typeReadable = parcel.readString() ?: ""
        isCrypt = parcel.readByte().toInt() != 0
        isAlias = parcel.readByte().toInt() != 0
        isCache = parcel.readByte().toInt() != 0
        isPinned = parcel.readByte().toInt() != 0
        isDrawerPinned = parcel.readByte().toInt() != 0
        isPathAlias = parcel.readByte().toInt() != 0
    }

    fun hasTrashCan(): Boolean = when (type) {
        GOOGLE_DRIVE, PCLOUD, YANDEX -> true
        else -> false
    }

    val isDirectoryModifiedTimeSupported: Boolean
        get() = when (type) {
            DROPBOX, B2, GOOGLE_PHOTOS -> false
            else -> true
        }

    val isOAuth: Boolean
        get() = when (type) {
            PCLOUD,
            PREMIUMIZEME,
            BOX,
            PUTIO,
            SHAREFILE,
            ONEDRIVE,
            YANDEX,
            AMAZON_DRIVE,
            GOOGLE_PHOTOS,
            GOOGLE_DRIVE,
            GOOGLE_CLOUD_STORAGE,
            DROPBOX,
            JOTTACLOUD,
            MAILRU -> true
            else -> false
        }

    fun hasLinkSupport(): Boolean =
        !(isRemoteType(CRYPT, LOCAL, SAFW) || isPathAlias)

    fun hasSyncSupport(): Boolean =
        !(isRemoteType(LOCAL, SAFW) || isPathAlias)

    fun setType(type: String) {
        this.typeReadable = type
        this.type = getTypeFromString(type)
    }

    fun setIsCrypt(isCrypt: Boolean): RemoteItem {
        this.isCrypt = isCrypt
        return this
    }

    fun setIsAlias(isAlias: Boolean): RemoteItem {
        this.isAlias = isAlias
        return this
    }

    fun setIsPathAlias(pathAlias: Boolean) {
        this.isPathAlias = pathAlias
    }

    fun setIsCache(isCache: Boolean): RemoteItem {
        this.isCache = isCache
        return this
    }

    fun pin(isPinned: Boolean): RemoteItem {
        this.isPinned = isPinned
        return this
    }

    fun setDrawerPinned(isPinned: Boolean): RemoteItem {
        this.isDrawerPinned = isPinned
        return this
    }

    @Deprecated("Use typeReadable")
    fun isRemoteType(vararg remotes: Int): Boolean = remotes.any { this.type == it }

    var displayName: String
        get() = _displayName ?: name
        set(value) {
            _displayName = value
        }

    @Deprecated("Use typeReadable")
    private fun getTypeFromString(type: String): Int = when (type) {
        SafConstants.SAF_REMOTE_NAME -> SAFW
        "alias" -> ALIAS
        "amazon cloud drive" -> AMAZON_DRIVE
        "azureblob" -> AZUREBLOB
        "b2" -> B2
        "box" -> BOX
        "cache" -> CACHE
        "chunker" -> CHUNKER
        "crypt" -> CRYPT
        "dropbox" -> DROPBOX
        "drive" -> GOOGLE_DRIVE
        "fichier" -> FICHIER
        "ftp" -> FTP
        "google cloud storage" -> GOOGLE_CLOUD_STORAGE
        "google photos" -> GOOGLE_PHOTOS
        "http" -> HTTP
        "swift" -> SWIFT
        "jottacloud" -> JOTTACLOUD
        "koofr" -> KOOFR
        "local" -> LOCAL
        "mega" -> MEGA
        "onedrive" -> ONEDRIVE
        "opendrive" -> OPENDRIVE
        "pcloud" -> PCLOUD
        "qingstor" -> QINGSTOR
        "s3" -> S3
        "sftp" -> SFTP
        "union" -> UNION
        "webdav" -> WEBDAV
        "yandex" -> YANDEX
        "sharefile" -> SHAREFILE
        "mailru" -> MAILRU
        "putio" -> PUTIO
        "premiumizeme" -> PREMIUMIZEME
        else -> -1
    }

    val remoteIcon: Int
        get() = getRemoteIcon(type)

    fun getRemoteIcon(type: Int): Int {
        if (isCrypt) {
            return R.drawable.ic_lock_black
        }
        return when (type) {
            SAFW -> R.drawable.ic_tablet_cellphone
            AMAZON_DRIVE -> R.drawable.ic_amazon
            AZUREBLOB -> R.drawable.ic_azure_storage_blob_logo
            B2 -> R.drawable.ic_backblaze_b2_black
            GOOGLE_DRIVE -> R.drawable.ic_google_drive
            DROPBOX -> R.drawable.ic_dropbox
            GOOGLE_CLOUD_STORAGE -> R.drawable.ic_google
            GOOGLE_PHOTOS -> R.drawable.ic_google_photos
            KOOFR -> R.drawable.ic_koofr
            MEGA -> R.drawable.ic_mega_logo_black
            ONEDRIVE -> R.drawable.ic_onedrive
            OPENDRIVE -> R.drawable.ic_open_drive
            S3 -> R.drawable.ic_amazon
            BOX -> R.drawable.ic_box
            SFTP -> R.drawable.ic_terminal
            LOCAL -> R.drawable.ic_tablet_cellphone
            PCLOUD -> R.drawable.ic_pcloud
            UNION -> R.drawable.ic_union_24dp
            WEBDAV -> R.drawable.ic_webdav
            YANDEX -> R.drawable.ic_yandex_mono
            else -> R.drawable.ic_cloud
        }
    }

    override fun compareTo(other: RemoteItem): Int {
        if (isPinned && !other.isPinned) return -1
        if (!isPinned && other.isPinned) return 1
        return displayName.lowercase().compareTo(other.displayName.lowercase())
    }

    override fun equals(other: Any?): Boolean =
        other is RemoteItem && other.name == name && other.type == type

    override fun hashCode(): Int = Objects.hash(name, type)

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeString(name)
        dest.writeString(_displayName)
        dest.writeInt(type)
        dest.writeString(typeReadable)
        dest.writeByte(if (isCrypt) 1 else 0)
        dest.writeByte(if (isAlias) 1 else 0)
        dest.writeByte(if (isCache) 1 else 0)
        dest.writeByte(if (isPinned) 1 else 0)
        dest.writeByte(if (isDrawerPinned) 1 else 0)
        dest.writeByte(if (isPathAlias) 1 else 0)
    }

    companion object {
        const val SAFW = -10
        const val FICHIER = 1
        const val ALIAS = 2
        const val AMAZON_DRIVE = 3
        const val S3 = 4
        const val B2 = 5
        const val BOX = 6
        const val CACHE = 7
        const val SHAREFILE = 8
        const val DROPBOX = 9
        const val CRYPT = 10
        const val FTP = 11
        const val GOOGLE_CLOUD_STORAGE = 12
        const val GOOGLE_DRIVE = 13
        const val GOOGLE_PHOTOS = 14
        const val JOTTACLOUD = 16
        const val KOOFR = 17
        const val LOCAL = 18
        const val MAILRU = 19
        const val MEGA = 20
        const val AZUREBLOB = 21
        const val ONEDRIVE = 22
        const val OPENDRIVE = 23
        const val SWIFT = 24
        const val PCLOUD = 25
        const val PUTIO = 26
        const val QINGSTOR = 27
        const val SFTP = 28
        const val CHUNKER = 29
        const val UNION = 30
        const val WEBDAV = 31
        const val YANDEX = 32
        const val HTTP = 33
        const val PREMIUMIZEME = 34

        @JvmField
        val CREATOR: Parcelable.Creator<RemoteItem> = object : Parcelable.Creator<RemoteItem> {
            override fun createFromParcel(parcel: Parcel): RemoteItem = RemoteItem(parcel)
            override fun newArray(size: Int): Array<RemoteItem?> = arrayOfNulls(size)
        }

        @JvmStatic
        fun prepareDisplay(context: Context, items: MutableList<RemoteItem>): List<RemoteItem> {
            val pref = PreferenceManager.getDefaultSharedPreferences(context)
            val renamedRemotes = pref.getStringSet(
                context.getString(R.string.pref_key_renamed_remotes),
                emptySet()
            ).orEmpty()
            for (item in items) {
                if (renamedRemotes.contains(item.name)) {
                    item._displayName = pref.getString(
                        context.getString(R.string.pref_key_renamed_remote_prefix, item.name),
                        item.name
                    )
                }
            }
            return items
        }
    }
}
