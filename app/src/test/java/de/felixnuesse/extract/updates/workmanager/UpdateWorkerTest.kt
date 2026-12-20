package de.felixnuesse.extract.updates.workmanager

import org.junit.Assert.assertFalse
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
}
