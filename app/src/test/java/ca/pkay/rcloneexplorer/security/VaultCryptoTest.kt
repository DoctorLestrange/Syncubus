package ca.pkay.rcloneexplorer.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.AEADBadTagException

class VaultCryptoTest {

    // Smaller Argon2id cost solely for fast unit tests (production uses 64 MiB, t=3, p=2)
    private val testParams = VaultCrypto.KdfParams(memoryKiB = 8192, iterations = 1, parallelism = 1)

    @Test
    fun encryptDecryptRoundTrip() {
        val salt = VaultCrypto.generateSalt()
        assertEquals(64, salt.size)

        val key = VaultCrypto.deriveKey("StrongPass!2026".toCharArray(), salt, testParams)
        val plaintext = "secret-rclone-token=abcdef123456".toByteArray(Charsets.UTF_8)
        val aad = "syncubus.vault.v1:rclone.conf"

        val encrypted = VaultCrypto.encrypt(plaintext, key, aad)
        assertFalse(plaintext.contentEquals(encrypted))

        val decrypted = VaultCrypto.decrypt(encrypted, key, aad)
        assertArrayEquals(plaintext, decrypted)
    }

    @Test(expected = AEADBadTagException::class)
    fun wrongKeyIsRejected() {
        val salt = VaultCrypto.generateSalt()
        val key1 = VaultCrypto.deriveKey("CorrectPassword1!".toCharArray(), salt, testParams)
        val key2 = VaultCrypto.deriveKey("WrongPassword2!".toCharArray(), salt, testParams)
        val encrypted = VaultCrypto.encrypt("data".toByteArray(), key1, "aad")
        VaultCrypto.decrypt(encrypted, key2, "aad")
    }

    @Test(expected = AEADBadTagException::class)
    fun wrongAadIsRejected() {
        val salt = VaultCrypto.generateSalt()
        val key = VaultCrypto.deriveKey("CorrectPassword1!".toCharArray(), salt, testParams)
        val encrypted = VaultCrypto.encrypt("data".toByteArray(), key, "syncubus.vault.v1:secrets")
        VaultCrypto.decrypt(encrypted, key, "syncubus.vault.v1:tasks")
    }

    @Test(expected = AEADBadTagException::class)
    fun tamperedCiphertextIsRejected() {
        val salt = VaultCrypto.generateSalt()
        val key = VaultCrypto.deriveKey("CorrectPassword1!".toCharArray(), salt, testParams)
        val encrypted = VaultCrypto.encrypt("sensitive payload".toByteArray(), key, "aad")
        encrypted[encrypted.lastIndex] = (encrypted[encrypted.lastIndex].toInt() xor 0xFF).toByte()
        VaultCrypto.decrypt(encrypted, key, "aad")
    }

    @Test
    fun backupRoundTripAndSaltUniqueness() {
        val payload = "backup-zip-bytes".toByteArray()
        val pass = "BackupVaultPass#99".toCharArray()
        val b1 = VaultCrypto.encryptWithPassword(payload, pass, params = testParams)
        val b2 = VaultCrypto.encryptWithPassword(payload, pass, params = testParams)
        assertTrue(VaultCrypto.isEncryptedBackup(b1))
        assertFalse(b1.contentEquals(b2))
        assertArrayEquals(payload, VaultCrypto.decryptWithPassword(b1, pass))
        assertArrayEquals(payload, VaultCrypto.decryptWithPassword(b2, pass))
    }

    @Test(expected = AEADBadTagException::class)
    fun backupTamperedHeaderIsRejected() {
        val payload = "backup-zip-bytes".toByteArray()
        val pass = "BackupVaultPass#99".toCharArray()
        val backup = VaultCrypto.encryptWithPassword(payload, pass, params = testParams)
        assertEquals('2'.code.toByte(), backup[3])
        // Flip a byte inside the KDF salt header region (bytes 16..79); GCM AAD binding must reject it.
        backup[20] = (backup[20].toInt() xor 0x01).toByte()
        VaultCrypto.decryptWithPassword(backup, pass)
    }

    @Test
    fun legacySbk1BackupStillDecrypts() {
        val payload = "v043-backup-zip".toByteArray()
        val pass = "LegacyPass#43".toCharArray()
        val salt = VaultCrypto.generateSalt(64)
        val key = VaultCrypto.deriveKey(pass, salt, testParams)
        val envelope = VaultCrypto.encrypt(payload, key, "syncubus.backup.v1")
        VaultCrypto.zero(key)
        val header = java.nio.ByteBuffer.allocate(4 + 4 + 4 + 4 + 64)
            .put("SBK1".toByteArray(Charsets.US_ASCII))
            .putInt(testParams.memoryKiB)
            .putInt(testParams.iterations)
            .putInt(testParams.parallelism)
            .put(salt)
            .array()
        val legacyBackup = header + envelope
        assertTrue(VaultCrypto.isEncryptedBackup(legacyBackup))
        assertArrayEquals(payload, VaultCrypto.decryptWithPassword(legacyBackup, pass))
    }

    @Test
    fun hexRoundTripAndZeroing() {
        val salt = VaultCrypto.generateSalt(64)
        val hex = VaultCrypto.bytesToHex(salt)
        assertEquals(128, hex.length)
        assertArrayEquals(salt, VaultCrypto.hexToBytes(hex))

        VaultCrypto.zero(salt)
        assertTrue(salt.all { it == 0.toByte() })

        val chars = "secret".toCharArray()
        VaultCrypto.zero(chars)
        assertTrue(chars.all { it == '\u0000' })
    }

    @Test
    fun differentSaltsProduceDifferentKeys() {
        val pass = "SamePassword123!".toCharArray()
        val k1 = VaultCrypto.deriveKey(pass, VaultCrypto.generateSalt(), testParams)
        val k2 = VaultCrypto.deriveKey(pass, VaultCrypto.generateSalt(), testParams)
        assertNotEquals(VaultCrypto.bytesToHex(k1), VaultCrypto.bytesToHex(k2))
    }

    @Test
    fun passwordStrengthEstimator() {
        assertEquals(0, VaultCrypto.estimatePasswordStrength("short".toCharArray()))
        assertEquals(1, VaultCrypto.estimatePasswordStrength("simple12".toCharArray()))
        assertEquals(2, VaultCrypto.estimatePasswordStrength("BetterPass9".toCharArray()))
        assertEquals(3, VaultCrypto.estimatePasswordStrength("Sup3r!Str0ng#Vault2026".toCharArray()))
    }
}
