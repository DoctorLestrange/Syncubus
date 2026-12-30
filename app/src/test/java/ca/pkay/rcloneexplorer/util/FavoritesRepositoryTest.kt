package ca.pkay.rcloneexplorer.util

import ca.pkay.rcloneexplorer.Items.FavoriteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoritesRepositoryTest {

    @Test
    fun normalizeAndParentPaths_handleRootNestedAndTrailingSlash() {
        assertEquals("//gdrive", FavoriteItem.normalizePath("gdrive", ""))
        assertEquals("//gdrive", FavoriteItem.normalizePath("gdrive", "//gdrive"))
        assertEquals("//gdrive", FavoriteItem.normalizePath("gdrive", "//gdrive/"))
        assertEquals("/", FavoriteItem.normalizePath("gdrive", "/"))
        assertEquals("Docs/Finance", FavoriteItem.normalizePath("gdrive", "Docs/Finance/"))
        assertEquals("/Docs/Finance", FavoriteItem.normalizePath("gdrive", "/Docs/Finance/"))
        // Leading and trailing spaces on remote names/paths are significant and must be preserved.
        assertEquals(" leading/trailing ", FavoriteItem.normalizePath("gdrive", " leading/trailing "))
        assertEquals(" leading/trailing ", FavoriteItem.normalizePath("gdrive", " leading/trailing /"))

        assertEquals("//gdrive", FavoriteItem.extractParentPath("gdrive", "//gdrive"))
        assertEquals("//gdrive", FavoriteItem.extractParentPath("gdrive", "report.pdf"))
        assertEquals("//gdrive", FavoriteItem.extractParentPath("gdrive", "/report.pdf"))
        assertEquals("Docs/Finance", FavoriteItem.extractParentPath("gdrive", "Docs/Finance/report.pdf"))
        assertEquals("Docs", FavoriteItem.extractParentPath("gdrive", "Docs/Finance/"))

        assertEquals("/", FavoriteItem.displayParentPath("gdrive", "report.pdf"))
        assertEquals("/", FavoriteItem.displayParentPath("gdrive", "//gdrive"))
        assertEquals("Docs/Finance", FavoriteItem.displayParentPath("gdrive", "Docs/Finance/report.pdf"))
        assertTrue(FavoriteItem.isRootPath("gdrive", "//gdrive/"))
        assertTrue(FavoriteItem.isRootPath("gdrive", "/"))
        assertFalse(FavoriteItem.isRootPath("gdrive", "Docs"))
    }

    @Test
    fun buildMovedPath_handlesRootAndSubfolders() {
        assertEquals("report.pdf", FavoriteItem.buildMovedPath("gdrive", "//gdrive", "report.pdf"))
        assertEquals("/report.pdf", FavoriteItem.buildMovedPath("gdrive", "/", "report.pdf"))
        assertEquals("Archive/report.pdf", FavoriteItem.buildMovedPath("gdrive", "Archive", "report.pdf"))
        assertEquals("Archive/2026/report.pdf", FavoriteItem.buildMovedPath("gdrive", "Archive/2026/", "report.pdf"))
    }

    @Test
    fun favoriteItemJsonRoundTrip_preservesAllFields() {
        val original = FavoriteItem(
            id = 7L,
            remoteName = "gdrive",
            path = "Movies/trip.mp4",
            name = "trip.mp4",
            size = 123456L,
            modTime = 1700000000000L,
            mimeType = "video/mp4",
            isDir = false,
            startAtRoot = true,
            addedAt = 1700000100000L
        )
        val decoded = FavoriteItem.fromString(original.toJsonString())
        assertEquals(original, decoded)
    }

    @Test
    fun filterAndSort_filtersByTypeQueryAndRemoteAndSortsAllOrders() {
        val entries = listOf(
            FavoritesRepository.FavoriteDisplayEntry(
                favorite = FavoriteItem(1, "alpha", "Docs/budget.xlsx", "budget.xlsx", isDir = false, addedAt = 100L),
                remote = null,
                fileItem = null
            ),
            FavoritesRepository.FavoriteDisplayEntry(
                favorite = FavoriteItem(2, "beta", "Media", "Media", isDir = true, addedAt = 300L),
                remote = null,
                fileItem = null
            ),
            FavoritesRepository.FavoriteDisplayEntry(
                favorite = FavoriteItem(3, "alpha", "Archive/clip.mp4", "clip.mp4", isDir = false, addedAt = 200L),
                remote = null,
                fileItem = null
            )
        )

        val onlyFiles = FavoritesRepository.filterAndSort(
            entries, "", FavoritesRepository.ItemFilter.FILES_ONLY, null, FavoritesRepository.SortOrder.NAME_ASC
        )
        assertEquals(listOf("budget.xlsx", "clip.mp4"), onlyFiles.map { it.favorite.name })

        val onlyFolders = FavoritesRepository.filterAndSort(
            entries, "", FavoritesRepository.ItemFilter.FOLDERS_ONLY, null, FavoritesRepository.SortOrder.NAME_ASC
        )
        assertEquals(listOf("Media"), onlyFolders.map { it.favorite.name })

        val byRemote = FavoritesRepository.filterAndSort(
            entries, "", FavoritesRepository.ItemFilter.BOTH, "alpha", FavoritesRepository.SortOrder.ADDED_DESC
        )
        assertEquals(listOf("clip.mp4", "budget.xlsx"), byRemote.map { it.favorite.name })

        val byQuery = FavoritesRepository.filterAndSort(
            entries, "archive", FavoritesRepository.ItemFilter.BOTH, null, FavoritesRepository.SortOrder.NAME_ASC
        )
        assertEquals(listOf("clip.mp4"), byQuery.map { it.favorite.name })

        val addedAsc = FavoritesRepository.filterAndSort(
            entries, "", FavoritesRepository.ItemFilter.BOTH, null, FavoritesRepository.SortOrder.ADDED_ASC
        )
        assertEquals(listOf("budget.xlsx", "clip.mp4", "Media"), addedAsc.map { it.favorite.name })

        val nameDesc = FavoritesRepository.filterAndSort(
            entries, "", FavoritesRepository.ItemFilter.BOTH, null, FavoritesRepository.SortOrder.NAME_DESC
        )
        assertEquals(listOf("Media", "clip.mp4", "budget.xlsx"), nameDesc.map { it.favorite.name })

        val remoteAsc = FavoritesRepository.filterAndSort(
            entries, "", FavoritesRepository.ItemFilter.BOTH, null, FavoritesRepository.SortOrder.REMOTE_ASC
        )
        assertEquals(listOf("budget.xlsx", "clip.mp4", "Media"), remoteAsc.map { it.favorite.name })
    }
}
