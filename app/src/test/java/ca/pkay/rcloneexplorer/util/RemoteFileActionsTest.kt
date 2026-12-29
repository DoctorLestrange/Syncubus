package ca.pkay.rcloneexplorer.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteFileActionsTest {

    @Test
    fun isStreamable_matchesOnlyAudioAndVideoFiles() {
        assertTrue(RemoteFileActions.isStreamable("video/mp4", isDir = false))
        assertTrue(RemoteFileActions.isStreamable("audio/mpeg", isDir = false))
        assertFalse(RemoteFileActions.isStreamable("video/mp4", isDir = true))
        assertFalse(RemoteFileActions.isStreamable("audio/flac", isDir = true))
        assertFalse(RemoteFileActions.isStreamable("application/pdf", isDir = false))
        assertFalse(RemoteFileActions.isStreamable("application/octet-stream", isDir = false))
        assertFalse(RemoteFileActions.isStreamable("", isDir = false))
        assertFalse(RemoteFileActions.isStreamable(null, isDir = false))
    }

    @Test
    fun buildRenameTargetPath_handlesValidAndInvalidNames() {
        assertEquals("bar.txt", RemoteFileActions.buildRenameTargetPath("foo.txt", "bar.txt"))
        assertEquals("/bar.txt", RemoteFileActions.buildRenameTargetPath("/foo.txt", "bar.txt"))
        assertEquals("Docs/2026/new.pdf", RemoteFileActions.buildRenameTargetPath("Docs/2026/old.pdf", "new.pdf"))
        assertEquals("/Docs/renamed", RemoteFileActions.buildRenameTargetPath("/Docs/orig/", "  renamed  "))

        assertNull(RemoteFileActions.buildRenameTargetPath("Docs/old.pdf", ""))
        assertNull(RemoteFileActions.buildRenameTargetPath("Docs/old.pdf", "   "))
        assertNull(RemoteFileActions.buildRenameTargetPath("Docs/old.pdf", "."))
        assertNull(RemoteFileActions.buildRenameTargetPath("Docs/old.pdf", ".."))
        assertNull(RemoteFileActions.buildRenameTargetPath("Docs/old.pdf", "a/b.pdf"))
        assertNull(RemoteFileActions.buildRenameTargetPath("Docs/old.pdf", "a\\b.pdf"))
        assertNull(RemoteFileActions.buildRenameTargetPath("Docs/old.pdf", "bad\u0000name"))
        assertNull(RemoteFileActions.buildRenameTargetPath("/", "new"))
        assertNull(RemoteFileActions.buildRenameTargetPath("", "new"))
    }

    @Test
    fun normalizeOpenTargetPath_andResolveParentPathForMove() {
        assertEquals("//gdrive", RemoteFileActions.normalizeOpenTargetPath("gdrive", ""))
        assertEquals("//gdrive", RemoteFileActions.normalizeOpenTargetPath("gdrive", "   "))
        assertEquals("//gdrive", RemoteFileActions.normalizeOpenTargetPath("gdrive", "/"))
        assertEquals("Docs/Finance", RemoteFileActions.normalizeOpenTargetPath("gdrive", "Docs/Finance/"))
        assertEquals("/Docs/Finance", RemoteFileActions.normalizeOpenTargetPath("gdrive", "/Docs/Finance"))

        assertEquals("//gdrive", RemoteFileActions.resolveParentPathForMove("gdrive", "report.pdf"))
        assertEquals("//gdrive", RemoteFileActions.resolveParentPathForMove("gdrive", "/report.pdf"))
        assertEquals("Docs/Finance", RemoteFileActions.resolveParentPathForMove("gdrive", "Docs/Finance/report.pdf"))
        assertEquals("/Docs", RemoteFileActions.resolveParentPathForMove("gdrive", "/Docs/sub/"))
    }

    @Test
    fun descendantPathChecksAndRemappingRespectSegmentBoundaries() {
        assertTrue(RemoteFileActions.isDescendantPath("Docs/Old/a.txt", "Docs/Old"))
        assertTrue(RemoteFileActions.isDescendantPath("Docs/Old/Sub/a.txt", "Docs/Old/"))
        assertFalse(RemoteFileActions.isDescendantPath("Docs/Old", "Docs/Old"))
        assertFalse(RemoteFileActions.isDescendantPath("Docs/Older/a.txt", "Docs/Old"))
        assertFalse(RemoteFileActions.isDescendantPath("a.txt", ""))

        assertEquals(
            "Docs/New/Sub/a.txt",
            RemoteFileActions.remapDescendantPath("Docs/Old/Sub/a.txt", "Docs/Old", "Docs/New")
        )
        assertEquals(
            "/Docs/New/a.txt",
            RemoteFileActions.remapDescendantPath("/Docs/Old/a.txt", "/Docs/Old/", "/Docs/New/")
        )
        assertNull(RemoteFileActions.remapDescendantPath("Docs/Older/a.txt", "Docs/Old", "Docs/New"))
        assertNull(RemoteFileActions.remapDescendantPath("Docs/Old", "Docs/Old", "Docs/New"))
    }

    @Test
    fun menuVisibilityHelpersRespectDirsAndOpenFolderFlag() {
        assertTrue(RemoteFileActions.shouldShowOpenAs(isDir = false))
        assertFalse(RemoteFileActions.shouldShowOpenAs(isDir = true))
        assertTrue(RemoteFileActions.shouldShowOpenContainingFolder(showOpenContainingFolder = true, isDir = false))
        assertFalse(RemoteFileActions.shouldShowOpenContainingFolder(showOpenContainingFolder = true, isDir = true))
        assertFalse(RemoteFileActions.shouldShowOpenContainingFolder(showOpenContainingFolder = false, isDir = false))
        assertTrue(RemoteFileActions.shouldShowOpenContainingFolder(showOpenContainingFolder = false, isDir = true, favoritesMode = true))
        assertTrue(RemoteFileActions.shouldShowOpenContainingFolder(showOpenContainingFolder = false, isDir = false, favoritesMode = true))
        assertTrue(RemoteFileActions.shouldShowWriteActions(favoritesMode = false))
        assertFalse(RemoteFileActions.shouldShowWriteActions(favoritesMode = true))
    }
}
