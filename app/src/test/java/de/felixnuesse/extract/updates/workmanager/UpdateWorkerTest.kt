package de.felixnuesse.extract.updates.workmanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateWorkerTest {

    @Test
    fun isNewerVersion_handlesSemanticComparisons() {
        assertTrue(UpdateWorker.isNewerVersion("0.2.0", "0.2.1"))
        assertTrue(UpdateWorker.isNewerVersion("0.2.0", "0.10.0"))
        assertTrue(UpdateWorker.isNewerVersion("0.2.0-DEBUG", "v0.2.1"))
        assertTrue(UpdateWorker.isNewerVersion("0.2", "0.2.1"))
        assertFalse(UpdateWorker.isNewerVersion("0.2.0", "0.2.0"))
        assertFalse(UpdateWorker.isNewerVersion("0.2.0-DEBUG", "v0.2.0"))
        assertFalse(UpdateWorker.isNewerVersion("0.10.0", "0.2.9"))
        assertFalse(UpdateWorker.isNewerVersion("1.0.0", "0.9.9"))
        assertFalse(UpdateWorker.isNewerVersion("0.2.0", "invalid"))
        assertFalse(UpdateWorker.isNewerVersion("", "0.2.0"))
    }

    @Test
    fun isNewerVersion_handlesPrereleasePrecedence() {
        assertTrue(UpdateWorker.isNewerVersion("0.2.4-rc.1", "0.2.4"))
        assertFalse(UpdateWorker.isNewerVersion("0.2.4", "0.2.4-rc.1"))
        assertTrue(UpdateWorker.isNewerVersion("0.2.4-alpha.1", "0.2.4-beta.1"))
        assertTrue(UpdateWorker.isNewerVersion("0.2.4-rc.1", "0.2.4-rc.2"))
        assertTrue(UpdateWorker.isNewerVersion("0.2.4-rc.2", "0.2.4-rc.10"))
        assertFalse(UpdateWorker.isNewerVersion("0.2.4-rc.2", "0.2.4-rc.2"))
    }

    @Test
    fun shouldRetryHttpStatus_handlesRateLimitsAndServerErrors() {
        assertTrue(UpdateWorker.shouldRetryHttpStatus(429, null, null))
        assertTrue(UpdateWorker.shouldRetryHttpStatus(500, null, null))
        assertTrue(UpdateWorker.shouldRetryHttpStatus(503, null, null))
        assertTrue(UpdateWorker.shouldRetryHttpStatus(403, "0", null))
        assertTrue(UpdateWorker.shouldRetryHttpStatus(403, "59", "60"))
        assertFalse(UpdateWorker.shouldRetryHttpStatus(403, "59", null))
        assertFalse(UpdateWorker.shouldRetryHttpStatus(404, null, null))
        assertFalse(UpdateWorker.shouldRetryHttpStatus(400, null, null))
    }

    @Test
    fun parseLatestRelease_extractsTagAssetsAndChecksums() {
        val json = """
            {
              "tag_name": "v0.2.4",
              "draft": false,
              "prerelease": false,
              "body": "Release notes here",
              "assets": [
                {
                  "name": "syncubus_v0.2.4-oss-arm64-v8a-release.apk",
                  "browser_download_url": "https://github.com/DoctorLestrange/Syncubus/releases/download/v0.2.4/syncubus_v0.2.4-oss-arm64-v8a-release.apk"
                },
                {
                  "name": "syncubus_v0.2.4-oss-universal-release.apk",
                  "browser_download_url": "https://github.com/DoctorLestrange/Syncubus/releases/download/v0.2.4/syncubus_v0.2.4-oss-universal-release.apk"
                },
                {
                  "name": "SHA256SUMS.txt",
                  "browser_download_url": "https://github.com/DoctorLestrange/Syncubus/releases/download/v0.2.4/SHA256SUMS.txt"
                }
              ]
            }
        """.trimIndent()

        val arm64 = UpdateWorker.parseLatestRelease(json, "arm64-v8a")
        assertNotNull(arm64)
        assertEquals("0.2.4", arm64!!.version)
        assertEquals("v0.2.4", arm64.tagName)
        assertEquals("syncubus_v0.2.4-oss-arm64-v8a-release.apk", arm64.apkName)
        assertEquals(
            "https://github.com/DoctorLestrange/Syncubus/releases/download/v0.2.4/SHA256SUMS.txt",
            arm64.checksumsUrl
        )

        val fallback = UpdateWorker.parseLatestRelease(json, "riscv64")
        assertNotNull(fallback)
        assertEquals("syncubus_v0.2.4-oss-universal-release.apk", fallback!!.apkName)

        assertNull(UpdateWorker.parseLatestRelease("""{"tag_name":"v0.2.5","draft":true}"""))
        assertNull(UpdateWorker.parseLatestRelease("""{"tag_name":"v0.2.5-rc.1","prerelease":true}"""))
    }
}
