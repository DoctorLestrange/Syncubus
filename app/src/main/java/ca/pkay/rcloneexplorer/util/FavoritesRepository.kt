package ca.pkay.rcloneexplorer.util

import android.content.Context
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Items.FavoriteItem
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.security.VaultManager
import java.util.Locale
import java.util.concurrent.Executors

object FavoritesRepository {

    enum class ItemFilter {
        BOTH,
        FILES_ONLY,
        FOLDERS_ONLY
    }

    enum class SortOrder {
        NAME_ASC,
        NAME_DESC,
        ADDED_DESC,
        ADDED_ASC,
        REMOTE_ASC
    }

    data class FavoriteDisplayEntry(
        val favorite: FavoriteItem,
        val remote: RemoteItem?,
        val fileItem: FileItem?
    ) {
        val isRemoteAvailable: Boolean get() = remote != null
        val remoteDisplayName: String get() = remote?.displayName ?: favorite.remoteName
    }

    const val PREF_SORT_ORDER = "pref_favorites_sort_order"
    private val syncExecutor = Executors.newSingleThreadExecutor()

    fun buildFavoriteItem(
        remote: RemoteItem,
        fileItem: FileItem,
        addedAt: Long = System.currentTimeMillis()
    ): FavoriteItem {
        val normalizedPath = FavoriteItem.normalizePath(remote.name, fileItem.path)
        val displayName = if (fileItem.name.isBlank() || normalizedPath == "//${remote.name}") {
            remote.displayName
        } else {
            fileItem.name
        }
        return FavoriteItem(
            remoteName = remote.name,
            path = normalizedPath,
            name = displayName,
            size = if (fileItem.isDir) -1L else fileItem.size,
            modTime = fileItem.modTime,
            mimeType = if (fileItem.isDir) null else fileItem.mimeType,
            isDir = fileItem.isDir,
            startAtRoot = fileItem.isStartAtRoot,
            addedAt = addedAt
        )
    }

    fun buildFolderFavorite(
        remote: RemoteItem,
        folderPath: String,
        startAtRoot: Boolean = false,
        addedAt: Long = System.currentTimeMillis()
    ): FavoriteItem {
        val normalizedPath = FavoriteItem.normalizePath(remote.name, folderPath)
        val name = if (normalizedPath == "//${remote.name}") {
            remote.displayName
        } else {
            normalizedPath.substringAfterLast('/')
        }
        return FavoriteItem(
            remoteName = remote.name,
            path = normalizedPath,
            name = name.ifBlank { remote.displayName },
            size = -1L,
            modTime = -1L,
            mimeType = null,
            isDir = true,
            startAtRoot = startAtRoot,
            addedAt = addedAt
        )
    }

    fun filterAndSort(
        entries: List<FavoriteDisplayEntry>,
        query: String,
        itemFilter: ItemFilter,
        selectedRemoteName: String?,
        sortOrder: SortOrder
    ): List<FavoriteDisplayEntry> {
        val normalizedQuery = query.trim().lowercase(Locale.ROOT)
        val filtered = entries.filter { entry ->
            val fav = entry.favorite
            val typeOk = when (itemFilter) {
                ItemFilter.BOTH -> true
                ItemFilter.FILES_ONLY -> !fav.isDir
                ItemFilter.FOLDERS_ONLY -> fav.isDir
            }
            if (!typeOk) return@filter false
            if (selectedRemoteName != null && fav.remoteName != selectedRemoteName) {
                return@filter false
            }
            if (normalizedQuery.isEmpty()) {
                true
            } else {
                fav.name.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                    fav.path.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                    entry.remoteDisplayName.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                    fav.remoteName.lowercase(Locale.ROOT).contains(normalizedQuery)
            }
        }
        val comparator: Comparator<FavoriteDisplayEntry> = when (sortOrder) {
            SortOrder.NAME_ASC -> compareBy(
                { it.favorite.name.lowercase(Locale.ROOT) },
                { it.remoteDisplayName.lowercase(Locale.ROOT) }
            )
            SortOrder.NAME_DESC -> compareByDescending<FavoriteDisplayEntry> {
                it.favorite.name.lowercase(Locale.ROOT)
            }.thenBy { it.remoteDisplayName.lowercase(Locale.ROOT) }
            SortOrder.ADDED_DESC -> compareByDescending<FavoriteDisplayEntry> {
                it.favorite.addedAt
            }.thenBy { it.favorite.name.lowercase(Locale.ROOT) }
            SortOrder.ADDED_ASC -> compareBy(
                { it.favorite.addedAt },
                { it.favorite.name.lowercase(Locale.ROOT) }
            )
            SortOrder.REMOTE_ASC -> compareBy(
                { it.remoteDisplayName.lowercase(Locale.ROOT) },
                { !it.favorite.isDir },
                { it.favorite.name.lowercase(Locale.ROOT) }
            )
        }
        return filtered.sortedWith(comparator)
    }

    fun getAllFavorites(context: Context): List<FavoriteItem> {
        return DatabaseHandler.getInstance(context.applicationContext).allFavorites
    }

    fun getFavoritePathsForRemote(context: Context, remoteName: String): Set<String> {
        return DatabaseHandler.getInstance(context.applicationContext).getFavoritePathsForRemote(remoteName)
    }

    fun getAllFavoriteKeys(context: Context): Set<Pair<String, String>> {
        return DatabaseHandler.getInstance(context.applicationContext).getAllFavoriteKeys()
    }

    fun isFavorite(context: Context, remoteName: String, path: String): Boolean {
        return DatabaseHandler.getInstance(context.applicationContext).isFavorite(remoteName, path)
    }

    fun addOrUpdate(context: Context, item: FavoriteItem): FavoriteItem? {
        val appCtx = context.applicationContext
        if (VaultManager.isLocked(appCtx)) return null
        val saved = DatabaseHandler.getInstance(appCtx).upsertFavorite(item)
        syncVaultAsync(appCtx)
        return saved
    }

    fun remove(context: Context, remoteName: String, path: String): Boolean {
        val appCtx = context.applicationContext
        if (VaultManager.isLocked(appCtx)) return false
        val deleted = DatabaseHandler.getInstance(appCtx).deleteFavorite(remoteName, path)
        if (deleted > 0) {
            syncVaultAsync(appCtx)
        }
        return deleted > 0
    }

    /**
     * Toggles favorite state for [item]. Returns `true` if now favorited, `false` if removed.
     */
    fun toggle(context: Context, item: FavoriteItem): Boolean {
        val appCtx = context.applicationContext
        if (VaultManager.isLocked(appCtx)) return false
        val db = DatabaseHandler.getInstance(appCtx)
        val nowFavorited = if (db.isFavorite(item.remoteName, item.path)) {
            db.deleteFavorite(item.remoteName, item.path)
            false
        } else {
            db.upsertFavorite(item)
            true
        }
        syncVaultAsync(appCtx)
        return nowFavorited
    }

    fun removeUnavailable(context: Context, validRemoteNames: Set<String>): Int {
        val appCtx = context.applicationContext
        if (VaultManager.isLocked(appCtx)) return 0
        val deleted = DatabaseHandler.getInstance(appCtx).deleteFavoritesByRemoteNamesNotIn(validRemoteNames)
        if (deleted > 0) {
            syncVaultAsync(appCtx)
        }
        return deleted
    }

    fun clearAll(context: Context): Int {
        val appCtx = context.applicationContext
        if (VaultManager.isLocked(appCtx)) return 0
        val deleted = DatabaseHandler.getInstance(appCtx).clearAllFavorites()
        if (deleted > 0) {
            syncVaultAsync(appCtx)
        }
        return deleted
    }

    fun handleItemRenamed(
        context: Context,
        remoteName: String,
        oldPath: String,
        newPath: String,
        newName: String,
        isDir: Boolean
    ) {
        val appCtx = context.applicationContext
        if (VaultManager.isLocked(appCtx)) return
        val changed = DatabaseHandler.getInstance(appCtx)
            .renameOrMoveFavorite(remoteName, oldPath, newPath, newName, isDir)
        if (changed) {
            syncVaultAsync(appCtx)
        }
    }

    fun handleItemMoved(
        context: Context,
        remoteName: String,
        oldPath: String,
        newLocation: String,
        itemName: String,
        isDir: Boolean
    ) {
        val newPath = FavoriteItem.buildMovedPath(remoteName, newLocation, itemName)
        handleItemRenamed(context, remoteName, oldPath, newPath, itemName, isDir)
    }

    fun handleItemDeleted(
        context: Context,
        remoteName: String,
        path: String,
        isDir: Boolean
    ) {
        val appCtx = context.applicationContext
        if (VaultManager.isLocked(appCtx)) return
        val deleted = DatabaseHandler.getInstance(appCtx).deleteFavoritesByPath(remoteName, path, isDir)
        if (deleted > 0) {
            syncVaultAsync(appCtx)
        }
    }

    fun handleRemoteDeleted(context: Context, remoteName: String) {
        val appCtx = context.applicationContext
        if (VaultManager.isLocked(appCtx)) return
        val deleted = DatabaseHandler.getInstance(appCtx).deleteFavoritesForRemote(remoteName)
        if (deleted > 0) {
            syncVaultAsync(appCtx)
        }
    }

    private fun syncVaultAsync(appCtx: Context) {
        if (!VaultManager.isVaultEnabled(appCtx) || !VaultManager.isUnlocked()) return
        syncExecutor.execute {
            if (VaultManager.isUnlocked()) {
                VaultManager.syncTasksToVault(appCtx)
            }
        }
    }
}
