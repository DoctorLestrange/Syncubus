package ca.pkay.rcloneexplorer.Items

import ca.pkay.rcloneexplorer.util.RemoteFileActions
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONObject

@Serializable
data class FavoriteItem(
    var id: Long = 0L,
    val remoteName: String,
    val path: String,
    val name: String,
    val size: Long = -1L,
    val modTime: Long = -1L,
    val mimeType: String? = null,
    val isDir: Boolean = false,
    val startAtRoot: Boolean = false,
    val addedAt: Long = 0L
) {
    fun toJsonString(): String = jsonFormat.encodeToString(this)

    fun asJSON(): JSONObject = JSONObject(toJsonString())

    fun toFileItem(remote: RemoteItem): FileItem = FileItem.fromStoredMetadata(
        remote = remote,
        rawPath = path,
        name = name,
        size = size,
        modTimeMs = modTime,
        mimeType = mimeType,
        isDir = isDir,
        startAtRoot = startAtRoot
    )

    companion object {
        const val TABLE_NAME = "favorites_table"
        const val COLUMN_NAME_ID = "favorite_id"
        const val COLUMN_NAME_REMOTE_NAME = "favorite_remote_name"
        const val COLUMN_NAME_PATH = "favorite_path"
        const val COLUMN_NAME_NAME = "favorite_name"
        const val COLUMN_NAME_SIZE = "favorite_size"
        const val COLUMN_NAME_MOD_TIME = "favorite_mod_time"
        const val COLUMN_NAME_MIME_TYPE = "favorite_mime_type"
        const val COLUMN_NAME_IS_DIR = "favorite_is_dir"
        const val COLUMN_NAME_START_AT_ROOT = "favorite_start_at_root"
        const val COLUMN_NAME_ADDED_AT = "favorite_added_at"

        private val jsonFormat = Json { ignoreUnknownKeys = true }

        fun fromString(json: String): FavoriteItem = jsonFormat.decodeFromString(json)

        fun normalizePath(remoteName: String, rawPath: String): String {
            val root = "//$remoteName"
            if (rawPath.isEmpty() || rawPath == root || rawPath == "$root/") {
                return root
            }
            if (rawPath == "/") {
                return "/"
            }
            return rawPath.trimEnd('/').ifEmpty { root }
        }

        fun extractParentPath(remoteName: String, rawPath: String): String {
            val root = "//$remoteName"
            val normalized = normalizePath(remoteName, rawPath)
            if (normalized == root || normalized == "/") {
                return root
            }
            return RemoteFileActions.resolveParentPathForMove(remoteName, normalized)
        }

        fun displayParentPath(remoteName: String, rawPath: String): String {
            val root = "//$remoteName"
            val parent = extractParentPath(remoteName, rawPath)
            return if (parent == root) "/" else parent
        }

        fun isRootPath(remoteName: String, rawPath: String): Boolean {
            val normalized = normalizePath(remoteName, rawPath)
            return normalized == "//$remoteName" || normalized == "/"
        }

        fun buildMovedPath(remoteName: String, newLocation: String, itemName: String): String {
            val root = "//$remoteName"
            val normalizedLocation = normalizePath(remoteName, newLocation)
            val rawMoved = when (normalizedLocation) {
                root -> itemName
                "/" -> "/$itemName"
                else -> "$normalizedLocation/$itemName"
            }
            return normalizePath(remoteName, rawMoved)
        }
    }
}
