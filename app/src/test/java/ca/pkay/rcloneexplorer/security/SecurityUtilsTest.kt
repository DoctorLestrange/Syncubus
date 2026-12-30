package ca.pkay.rcloneexplorer.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityUtilsTest {

    @Test
    fun isValidRemoteName_blocksInjectionAndDelimiters() {
        assertTrue(SecurityUtils.isValidRemoteName("gdrive"))
        assertTrue(SecurityUtils.isValidRemoteName("My_Cloud-2.0"))
        assertFalse(SecurityUtils.isValidRemoteName(""))
        assertFalse(SecurityUtils.isValidRemoteName("-config=/etc/passwd"))
        assertFalse(SecurityUtils.isValidRemoteName("--log-file=x"))
        assertFalse(SecurityUtils.isValidRemoteName("bad:name"))
        assertFalse(SecurityUtils.isValidRemoteName("bad/name"))
        assertFalse(SecurityUtils.isValidRemoteName("bad]name"))
        assertFalse(SecurityUtils.isValidRemoteName("bad\nname"))
        assertFalse(SecurityUtils.isValidRemoteName("a".repeat(65)))
    }

    @Test
    fun isSafeRemoteNameForExec_allowsLegacySpacesAndBlocksFlags() {
        assertTrue(SecurityUtils.isSafeRemoteNameForExec("My Google Drive"))
        assertTrue(SecurityUtils.isSafeRemoteNameForExec("local-saf"))
        assertFalse(SecurityUtils.isSafeRemoteNameForExec(""))
        assertFalse(SecurityUtils.isSafeRemoteNameForExec("-flag"))
        assertFalse(SecurityUtils.isSafeRemoteNameForExec("--config=/etc/x"))
        assertFalse(SecurityUtils.isSafeRemoteNameForExec("bad:remote"))
        assertFalse(SecurityUtils.isSafeRemoteNameForExec("bad/remote"))
        assertFalse(SecurityUtils.isSafeRemoteNameForExec("bad[remote]"))
        assertFalse(SecurityUtils.isSafeRemoteNameForExec("bad\nremote"))
    }

    @Test
    fun isSafeRelativePath_andSingleName_blockTraversal() {
        assertTrue(SecurityUtils.isSafeRelativePath(""))
        assertTrue(SecurityUtils.isSafeRelativePath("docs/2026/report.pdf"))
        assertFalse(SecurityUtils.isSafeRelativePath("docs/../secret"))
        assertFalse(SecurityUtils.isSafeRelativePath("docs/./file"))
        assertFalse(SecurityUtils.isSafeRelativePath("docs//file"))
        assertFalse(SecurityUtils.isSafeRelativePath("docs\\file"))
        assertFalse(SecurityUtils.isSafeRelativePath("docs/file\u0000.pdf"))

        assertTrue(SecurityUtils.isSafeSingleName("My Folder"))
        assertFalse(SecurityUtils.isSafeSingleName(""))
        assertFalse(SecurityUtils.isSafeSingleName("."))
        assertFalse(SecurityUtils.isSafeSingleName(".."))
        assertFalse(SecurityUtils.isSafeSingleName("a/b"))
        assertFalse(SecurityUtils.isSafeSingleName("a\\b"))
        assertFalse(SecurityUtils.isSafeSingleName("a\u0000b"))
        assertFalse(SecurityUtils.isSafeSingleName("a\nb"))
    }

    @Test
    fun isValidProxyConfig_enforcesSchemeHostPort() {
        assertTrue(SecurityUtils.isValidProxyConfig("http", "127.0.0.1", 8080))
        assertTrue(SecurityUtils.isValidProxyConfig("https", "proxy.example.com", 443))
        assertTrue(SecurityUtils.isValidProxyConfig("socks5h", "10.0.0.1", 1080))
        assertFalse(SecurityUtils.isValidProxyConfig("ftp", "proxy.example.com", 8080))
        assertFalse(SecurityUtils.isValidProxyConfig("http", "user@evil.com", 8080))
        assertFalse(SecurityUtils.isValidProxyConfig("http", "evil.com/path", 8080))
        assertFalse(SecurityUtils.isValidProxyConfig("http", "evil.com?x=1", 8080))
        assertFalse(SecurityUtils.isValidProxyConfig("http", "evil.com", 0))
        assertFalse(SecurityUtils.isValidProxyConfig("http", "evil.com", 70000))
    }

    @Test
    fun stripControlAndBidiChars_removesSpoofingOverrides() {
        val spoofed = "invoice\u202Efdp.exe\u0007\n"
        assertEquals("invoicefdp.exe", SecurityUtils.stripControlAndBidiChars(spoofed))
    }

    @Test
    fun redactSensitiveText_masksSecretsHeadersAndUserinfo() {
        val raw = "Authorization: Basic dXNlcjpwYXNz\nhttps://alice:hunter2@example.com/dav?token=abc123&sig=xyz\nBearer eyJhbGciOiJIUzI1NiJ9"
        val redacted = SecurityUtils.redactSensitiveText(raw)
        assertFalse(redacted.contains("dXNlcjpwYXNz"))
        assertFalse(redacted.contains("hunter2"))
        assertFalse(redacted.contains("abc123"))
        assertFalse(redacted.contains("xyz"))
        assertFalse(redacted.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertTrue(redacted.contains("***REDACTED***"))
        assertTrue(redacted.contains("https://***@example.com"))
    }
}
