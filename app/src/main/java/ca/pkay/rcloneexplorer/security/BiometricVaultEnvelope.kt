package ca.pkay.rcloneexplorer.security

import java.util.Arrays

/**
 * Binary envelope serializer for the Android Keystore-wrapped vault master key.
 *
 * Format:
 * - MAGIC (4 bytes): "SVB1"
 * - IV_LEN (1 byte unsigned): 12..32 bytes
 * - IV (IV_LEN bytes): cipher-generated random GCM IV
 * - CIPHERTEXT_AND_TAG (remaining bytes, >= 16 bytes for GCM tag)
 *
 * Zero Android framework imports so this class is 100% JVM unit-testable.
 */
object BiometricVaultEnvelope {

    private val MAGIC = byteArrayOf(
        'S'.code.toByte(),
        'V'.code.toByte(),
        'B'.code.toByte(),
        '1'.code.toByte()
    )
    private const val MIN_IV_LENGTH = 12
    private const val MAX_IV_LENGTH = 32
    private const val MIN_TAG_LENGTH = 16
    private const val AAD_PREFIX = "syncubus.vault.v1:bio_key:"

    data class ParsedEnvelope(
        val iv: ByteArray,
        val ciphertext: ByteArray
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is ParsedEnvelope) return false
            return iv.contentEquals(other.iv) && ciphertext.contentEquals(other.ciphertext)
        }

        override fun hashCode(): Int {
            return 31 * iv.contentHashCode() + ciphertext.contentHashCode()
        }
    }

    /**
     * Binds the biometric-wrapped key to the current vault's salt so a stale blob
     * can never be replayed across a different vault or after a password change.
     */
    fun buildAad(saltHex: String): ByteArray {
        val normalized = saltHex.trim().lowercase()
        require(normalized.isNotEmpty()) { "Vault salt must not be empty" }
        return (AAD_PREFIX + normalized).toByteArray(Charsets.UTF_8)
    }

    fun encode(iv: ByteArray, ciphertext: ByteArray): ByteArray {
        require(iv.size in MIN_IV_LENGTH..MAX_IV_LENGTH) {
            "IV length must be between $MIN_IV_LENGTH and $MAX_IV_LENGTH bytes"
        }
        require(ciphertext.size > MIN_TAG_LENGTH) {
            "Ciphertext must contain payload and GCM authentication tag"
        }
        val out = ByteArray(MAGIC.size + 1 + iv.size + ciphertext.size)
        System.arraycopy(MAGIC, 0, out, 0, MAGIC.size)
        out[MAGIC.size] = iv.size.toByte()
        System.arraycopy(iv, 0, out, MAGIC.size + 1, iv.size)
        System.arraycopy(ciphertext, 0, out, MAGIC.size + 1 + iv.size, ciphertext.size)
        return out
    }

    fun decode(envelope: ByteArray): ParsedEnvelope {
        val minHeader = MAGIC.size + 1
        require(envelope.size >= minHeader + MIN_IV_LENGTH + MIN_TAG_LENGTH) {
            "Biometric envelope is truncated or invalid"
        }
        for (i in MAGIC.indices) {
            if (envelope[i] != MAGIC[i]) {
                throw SecurityException("Invalid biometric envelope magic header")
            }
        }
        val ivLen = envelope[MAGIC.size].toInt() and 0xFF
        require(ivLen in MIN_IV_LENGTH..MAX_IV_LENGTH) {
            "Biometric envelope has invalid IV length: $ivLen"
        }
        val ivStart = minHeader
        val cipherStart = ivStart + ivLen
        require(envelope.size > cipherStart + MIN_TAG_LENGTH) {
            "Biometric envelope payload is truncated"
        }
        val iv = Arrays.copyOfRange(envelope, ivStart, cipherStart)
        val ciphertext = Arrays.copyOfRange(envelope, cipherStart, envelope.size)
        return ParsedEnvelope(iv = iv, ciphertext = ciphertext)
    }
}
