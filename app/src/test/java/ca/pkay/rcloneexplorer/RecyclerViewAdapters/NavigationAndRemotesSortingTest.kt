package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.util.SharedPreferencesUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationAndRemotesSortingTest {

    @Test
    fun normalizeTabKey_preservesValidTabsAndFallsBackToRemotes() {
        assertEquals(SharedPreferencesUtil.TAB_REMOTES, SharedPreferencesUtil.normalizeTabKey("remotes"))
        assertEquals(SharedPreferencesUtil.TAB_FAVORITES, SharedPreferencesUtil.normalizeTabKey("favorites"))
        assertEquals(SharedPreferencesUtil.TAB_AUTOMATION, SharedPreferencesUtil.normalizeTabKey("automation"))
        assertEquals(SharedPreferencesUtil.TAB_LOGS, SharedPreferencesUtil.normalizeTabKey("logs"))
        assertEquals(SharedPreferencesUtil.TAB_REMOTES, SharedPreferencesUtil.normalizeTabKey("unknown"))
        assertEquals(SharedPreferencesUtil.TAB_REMOTES, SharedPreferencesUtil.normalizeTabKey(null))
    }

    @Test
    fun sortPinnedFirst_ordersPinnedAndLegacyDrawerPinnedFirstAlphabetically() {
        val zebra = RemoteItem("zebra", "drive")
        val alpha = RemoteItem("alpha", "s3")
        val pinnedMid = RemoteItem("mid", "dropbox").apply { pin(true) }
        val legacyDrawerPinned = RemoteItem("beta", "webdav").apply { setDrawerPinned(true) }

        assertTrue(RemotesRecyclerViewAdapter.isEffectivelyPinned(pinnedMid))
        assertTrue(RemotesRecyclerViewAdapter.isEffectivelyPinned(legacyDrawerPinned))
        assertFalse(RemotesRecyclerViewAdapter.isEffectivelyPinned(alpha))

        val sorted = RemotesRecyclerViewAdapter.sortPinnedFirst(listOf(zebra, alpha, pinnedMid, legacyDrawerPinned))
        assertEquals(listOf("beta", "mid", "alpha", "zebra"), sorted.map { it.name })
    }

    @Test
    fun buildRows_insertsHeadersOnlyWhenPinnedRemotesExist() {
        val unpinnedOnly = listOf(RemoteItem("zeta", "drive"), RemoteItem("alpha", "s3"))
        val unpinnedRows = RemotesRecyclerViewAdapter.buildRows(unpinnedOnly)
        assertEquals(2, unpinnedRows.size)
        assertTrue(unpinnedRows.all { it is RemotesRecyclerViewAdapter.Row.Remote })

        val mixed = listOf(
            RemoteItem("zeta", "drive"),
            RemoteItem("alpha", "s3").apply { pin(true) }
        )
        val mixedRows = RemotesRecyclerViewAdapter.buildRows(mixed)
        assertEquals(4, mixedRows.size)
        assertTrue(mixedRows[0] is RemotesRecyclerViewAdapter.Row.Header)
        assertEquals("alpha", (mixedRows[1] as RemotesRecyclerViewAdapter.Row.Remote).item.name)
        assertTrue(mixedRows[2] is RemotesRecyclerViewAdapter.Row.Header)
        assertEquals("zeta", (mixedRows[3] as RemotesRecyclerViewAdapter.Row.Remote).item.name)
    }
}
