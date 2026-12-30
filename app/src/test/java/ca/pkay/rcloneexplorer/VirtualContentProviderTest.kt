package ca.pkay.rcloneexplorer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class VirtualContentProviderTest {

    private lateinit var provider: VirtualContentProvider

    @Before
    fun setUp() {
        provider = VirtualContentProvider()
    }

    @Test
    fun getChildName() {
        assertEquals("child:", VirtualContentProvider.getChildName("child:"))
        assertEquals("child", VirtualContentProvider.getChildName("remote:child"))
        assertEquals("child", VirtualContentProvider.getChildName("remote:parent/child"))
        assertEquals("child", VirtualContentProvider.getChildName("remote:parent/child/"))
        assertEquals("child", VirtualContentProvider.getChildName("remotes/remote:child"))
        assertEquals("child", VirtualContentProvider.getChildName("remotes/remote:/child"))
        assertEquals("child", VirtualContentProvider.getChildName("remotes/remote:/child/"))
        assertEquals("child", VirtualContentProvider.getChildName("remotes/remote:/parent/child"))
    }

    @Test
    fun getParent() {
        assertEquals("remote:", VirtualContentProvider.getParent("remote:child"))
        assertEquals("remote:parent", VirtualContentProvider.getParent("remote:parent/child"))
        assertEquals("remote:parent", VirtualContentProvider.getParent("remote:parent/child/"))
        assertEquals("remotes/remote:", VirtualContentProvider.getParent("remotes/remote:child"))
        assertEquals("remotes/remote:", VirtualContentProvider.getParent("remotes/remote:/child"))
        assertEquals("remotes/remote:", VirtualContentProvider.getParent("remotes/remote:/child/"))
        assertEquals("remotes/remote:/parent", VirtualContentProvider.getParent("remotes/remote:/parent/child"))
    }

    @Test
    fun getRclonePath() {
        assertEquals("dir/file.pdf", VirtualContentProvider.getRclonePath("remote:/dir/file.pdf"))
        assertEquals("dir/file.pdf", VirtualContentProvider.getRclonePath("remotes/remote:/dir/file.pdf"))
    }

    @Test
    fun isChildDocumentId() {
        assertTrue(provider.isChildDocument(VirtualContentProvider.ROOT_DOC_PREFIX, VirtualContentProvider.ROOT_DOC_PREFIX + "sub:/doc"))
        assertFalse(provider.isChildDocument(VirtualContentProvider.ROOT_DOC_PREFIX + "sub:/doc", VirtualContentProvider.ROOT_DOC_PREFIX))
        assertFalse(provider.isChildDocument(VirtualContentProvider.ROOT_DOC_PREFIX, VirtualContentProvider.ROOT_DOC_PREFIX + "sub/doc"))
        assertFalse(provider.isChildDocument(VirtualContentProvider.ROOT_DOC_PREFIX + "foo:/bar", VirtualContentProvider.ROOT_DOC_PREFIX + "foo:/barbaz"))
    }

    @Test
    fun getTargetDocumentId() {
        assertEquals("remotes/remote:/item", VirtualContentProvider.getTargetDocumentId("remotes/remote:/dir/item", "remotes/remote:"))
        assertEquals("remotes/remote:/item", VirtualContentProvider.getTargetDocumentId("remotes/remote:/dir/item", "remotes/remote:/"))
    }

    @Test(expected = VirtualContentProvider.DocumentIdException::class)
    fun getTargetDocumentIdRooted() {
        VirtualContentProvider.getTargetDocumentId(
            VirtualContentProvider.getRootedDocumentId("remote:/dir/item"),
            VirtualContentProvider.getRootedDocumentId("remotes/remote:/")
        )
    }

    @Test
    fun getTargetByChild() {
        assertEquals(
            "remotes/remote:/child",
            VirtualContentProvider.getTargetByChild("remotes/remote:/", "child")
        )
        assertEquals(
            "remotes/remote:/child",
            VirtualContentProvider.getTargetByChild("remotes/remote:", "child")
        )
    }

    @Test
    fun getNoRootId() {
        assertEquals(
            "remote:/item",
            VirtualContentProvider.getNoRootId(VirtualContentProvider.ROOT_DOC_PREFIX + "remote:/item")
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun getNoRootId_rejectsInvalidPrefix() {
        VirtualContentProvider.getNoRootId("invalid/prefix/remote:/item")
    }

    @Test
    fun getRootedDocumentId() {
        assertEquals(
            VirtualContentProvider.ROOT_DOC_PREFIX + "remote:/item",
            VirtualContentProvider.getRootedDocumentId("remote:/item")
        )
    }

    @Test
    fun getShortId() {
        assertEquals(
            "remote:/item",
            VirtualContentProvider.getShortId(VirtualContentProvider.ROOT_DOC_PREFIX + "remote:/item")
        )
    }

    @Test
    fun isRemoteDocument() {
        assertTrue(VirtualContentProvider.isRemoteDocument(VirtualContentProvider.ROOT_DOC_PREFIX + "gdrive:"))
    }

    @Test
    fun getRelativeItemPath() {
        val lsPath = "home/taxes/2020.pdf"
        val expectedPath = "/home/taxes/2020.pdf"
        val actualPath = VirtualContentProvider.getRelativeItemPath(lsPath)
        assertEquals(expectedPath, actualPath)
    }

    @Test
    fun getRemoteName() {
        val documentId = "dropbox:/sheet.xls"
        val expectedName = "dropbox"
        val actualName = VirtualContentProvider.getRemoteName(documentId)
        assertEquals(actualName, expectedName)
    }

    @Test
    fun isSafeDocumentId_rejectsTraversalAndControlChars() {
        assertTrue(VirtualContentProvider.isSafeDocumentId(VirtualContentProvider.ROOT_DOC_ID))
        assertTrue(VirtualContentProvider.isSafeDocumentId("rclone/remotes/gdrive:/Docs/file.txt"))
        assertTrue(VirtualContentProvider.isSafeDocumentId("gdrive:"))
        assertFalse(VirtualContentProvider.isSafeDocumentId(""))
        assertFalse(VirtualContentProvider.isSafeDocumentId("nocolon/path"))
        assertFalse(VirtualContentProvider.isSafeDocumentId(":leadingcolon"))
        assertFalse(VirtualContentProvider.isSafeDocumentId("gdrive:/Docs/../secret"))
        assertFalse(VirtualContentProvider.isSafeDocumentId("remotes/../gdrive:/Docs/file.txt"))
        assertFalse(VirtualContentProvider.isSafeDocumentId("gdrive:/Docs/./file"))
        assertFalse(VirtualContentProvider.isSafeDocumentId("gdrive:/Docs//file"))
        assertFalse(VirtualContentProvider.isSafeDocumentId("gdrive:/Docs\\file"))
        assertFalse(VirtualContentProvider.isSafeDocumentId("gdrive:/Docs/file\u0000.txt"))
        assertFalse(VirtualContentProvider.isSafeDocumentId("gdrive:/Docs/file\n.txt"))
    }
}
