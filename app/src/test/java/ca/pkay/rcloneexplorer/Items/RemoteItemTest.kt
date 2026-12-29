package ca.pkay.rcloneexplorer.Items

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteItemTest {

    @Test
    fun compareToOrdersPinnedFirstThenCaseInsensitiveDisplayName() {
        val alpha = RemoteItem("alpha", "drive").apply { displayName = "Alpha" }
        val beta = RemoteItem("beta", "drive").apply { displayName = "beta" }
        val zetaPinned = RemoteItem("zeta", "s3").apply {
            displayName = "Zeta"
            pin(true)
        }

        val sorted = listOf(beta, alpha, zetaPinned).sorted()
        assertEquals(listOf("zeta", "alpha", "beta"), sorted.map { it.name })
        assertTrue(alpha.compareTo(beta) < 0)
    }

    @Test
    fun equalsAndHashCodeMatchNameAndType() {
        val a1 = RemoteItem("gdrive", "drive").apply { displayName = "Personal" }
        val a2 = RemoteItem("gdrive", "drive").apply { displayName = "Work" }
        val otherType = RemoteItem("gdrive", "s3")
        val otherName = RemoteItem("onedrive", "drive")

        assertEquals(a1, a2)
        assertEquals(a1.hashCode(), a2.hashCode())
        assertNotEquals(a1, otherType)
        assertNotEquals(a1, otherName)
    }
}
