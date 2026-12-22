package ca.pkay.rcloneexplorer.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.nio.charset.StandardCharsets

class BiometricVaultEnvelopeTest {

    @Test
    fun encodeAndDecode_roundTripsIvAndCiphertext() {
        val iv = ByteArray(12) { (it + 1).toByte() }
        val ciphertext = ByteArray(32 + 16) { (it + 100).toByte() }

        val encoded = BiometricVaultEnvelope.encode(iv, ciphertext)
        val decoded = BiometricVaultEnvelope.decode(encoded)

        assertArrayEquals(iv, decoded.iv)
        assertArrayEquals(ciphertext, decoded.ciphertext)
    }

    @Test
    fun encodeAndDecode_supportsLongerValidIv() {
        val iv = ByteArray(16) { (it * 3).toByte() }
        val ciphertext = ByteArray(48) { (it + 7).toByte() }

        val encoded = BiometricVaultEnvelope.encode(iv, ciphertext)
        val decoded = BiometricVaultEnvelope.decode(encoded)

        assertArrayEquals(iv, decoded.iv)
        assertArrayEquals(ciphertext, decoded.ciphertext)
    }

    @Test(expected = SecurityException::class)
    fun decode_rejectsWrongMagicHeader() {
        val iv = ByteArray(12) { 1 }
        val ciphertext = ByteArray(48) { 2 }
        val encoded = BiometricVaultEnvelope.encode(iv, ciphertext)
        encoded[0] = 'X'.code.toByte()

        BiometricVaultEnvelope.decode(encoded)
    }

    @Test(expected = IllegalArgumentException::class)
    fun decode_rejectsTruncatedPayload() {
        BiometricVaultEnvelope.decode(byteArrayOf('S'.code.toByte(), 'V'.code.toByte(), 'B'.code.toByte(), '1'.code.toByte(), 12))
    }

    @Test(expected = IllegalArgumentException::class)
    fun decode_rejectsInvalidIvLength() {
        val iv = ByteArray(12) { 1 }
        val ciphertext = ByteArray(48) { 2 }
        val encoded = BiometricVaultEnvelope.encode(iv, ciphertext)
        encoded[4] = 8 // below minimum 12-byte GCM IV

        BiometricVaultEnvelope.decode(encoded)
    }

    @Test(expected = IllegalArgumentException::class)
    fun encode_rejectsShortCiphertext() {
        BiometricVaultEnvelope.encode(ByteArray(12), ByteArray(16))
    }

    @Test
    fun buildAad_normalizesCaseAndDiffersAcrossSalts() {
        val aadLower = BiometricVaultEnvelope.buildAad("abcd1234")
        val aadUpper = BiometricVaultEnvelope.buildAad("  ABCD1234  ")
        val aadOther = BiometricVaultEnvelope.buildAad("abcd1235")

        assertArrayEquals(aadLower, aadUpper)
        assertFalse(aadLower.contentEquals(aadOther))
        assertEquals(
            "syncubus.vault.v1:bio_key:abcd1234",
            String(aadLower, StandardCharsets.UTF_8)
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun buildAad_rejectsBlankSalt() {
        BiometricVaultEnvelope.buildAad("   ")
    }
}
