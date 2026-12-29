package ca.pkay.rcloneexplorer.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSearchEngineTest {

    @Test
    fun matchesByNameAndPath() {
        assertTrue(
            RemoteSearchEngine.matchesQuery(
                name = "Invoice_2026.pdf",
                path = "Finance/2026/Invoice_2026.pdf",
                isDir = false,
                normalizedQuery = "invoice",
                filter = RemoteSearchEngine.ItemFilter.BOTH
            )
        )
        assertTrue(
            RemoteSearchEngine.matchesQuery(
                name = "scan.pdf",
                path = "Taxes/2026/scan.pdf",
                isDir = false,
                normalizedQuery = "taxes",
                filter = RemoteSearchEngine.ItemFilter.BOTH
            )
        )
        assertFalse(
            RemoteSearchEngine.matchesQuery(
                name = "notes.txt",
                path = "Work/notes.txt",
                isDir = false,
                normalizedQuery = "photo",
                filter = RemoteSearchEngine.ItemFilter.BOTH
            )
        )
    }

    @Test
    fun respectsFileAndFolderFilters() {
        assertFalse(
            RemoteSearchEngine.matchesQuery(
                name = "Photos",
                path = "Media/Photos",
                isDir = true,
                normalizedQuery = "photo",
                filter = RemoteSearchEngine.ItemFilter.FILES_ONLY
            )
        )
        assertTrue(
            RemoteSearchEngine.matchesQuery(
                name = "Photos",
                path = "Media/Photos",
                isDir = true,
                normalizedQuery = "photo",
                filter = RemoteSearchEngine.ItemFilter.FOLDERS_ONLY
            )
        )
        assertFalse(
            RemoteSearchEngine.matchesQuery(
                name = "photo.jpg",
                path = "Media/photo.jpg",
                isDir = false,
                normalizedQuery = "photo",
                filter = RemoteSearchEngine.ItemFilter.FOLDERS_ONLY
            )
        )
    }

    @Test
    fun extractParentPathHandlesRootAndNested() {
        assertEquals("", RemoteSearchEngine.extractParentPath("file.txt"))
        assertEquals("", RemoteSearchEngine.extractParentPath("/file.txt"))
        assertEquals("Documents/2026", RemoteSearchEngine.extractParentPath("Documents/2026/report.pdf"))
        assertEquals("a/b", RemoteSearchEngine.extractParentPath("/a/b/c/"))
    }

    @Test
    fun matchesCaseInsensitivelyWithoutAllocations() {
        assertTrue(
            RemoteSearchEngine.matchesQuery(
                name = "Report_FINAL.PDF",
                path = "Archive/Report_FINAL.PDF",
                isDir = false,
                normalizedQuery = "rEpOrT_fInAl",
                filter = RemoteSearchEngine.ItemFilter.BOTH
            )
        )
        assertFalse(
            RemoteSearchEngine.matchesQuery(
                name = "Report.pdf",
                path = "Archive/Report.pdf",
                isDir = false,
                normalizedQuery = "",
                filter = RemoteSearchEngine.ItemFilter.BOTH
            )
        )
    }
}
