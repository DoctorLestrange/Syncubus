package ca.pkay.rcloneexplorer.security

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Core cryptographic primitives for the Syncubus non-recoverable password vault.
 *
 * - KDF: Argon2id (RFC 9106) via pure-Java BouncyCastle (works on Android API 23+)
 * - Salt: 64 bytes (512 bits) from SecureRandom
 * - AEAD: AES-256-GCM with unique 12-byte IV per encryption, 128-bit auth tag, and domain AAD
 * - Zero Android framework imports so this class is 100% JVM unit-testable.
 */
object VaultCrypto {

    const val VAULT_FORMAT_VERSION = 1
    const val SALT_LENGTH_BYTES = 64
    const val KEY_LENGTH_BYTES = 32
    const val GCM_IV_LENGTH_BYTES = 12
    const val GCM_TAG_LENGTH_BITS = 128

    // Mobile-safe RFC 9106 Argon2id defaults (memory-hard, resistant to GPU/ASIC cracking)
    const val DEFAULT_MEMORY_KIB = 65536 // 64 MiB
    const val DEFAULT_ITERATIONS = 3
    const val DEFAULT_PARALLELISM = 2

    // Upper bounds to prevent OOM/CPU DoS from corrupted or tampered vault metadata/backups
    const val MAX_MEMORY_KIB = 262144 // 256 MiB
    const val MAX_ITERATIONS = 16
    const val MAX_PARALLELISM = 8

    private val ENVELOPE_MAGIC = byteArrayOf('S'.code.toByte(), 'V'.code.toByte(), '0'.code.toByte(), '1'.code.toByte())
    private val BACKUP_MAGIC_V1 = byteArrayOf('S'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte(), '1'.code.toByte())
    private val BACKUP_MAGIC_V2 = byteArrayOf('S'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte(), '2'.code.toByte())
    private const val BACKUP_HEADER_LENGTH = 4 + 4 + 4 + 4 + SALT_LENGTH_BYTES // magic + mem + iter + par + salt

    private val secureRandom = SecureRandom()

    data class KdfParams(
        val memoryKiB: Int = DEFAULT_MEMORY_KIB,
        val iterations: Int = DEFAULT_ITERATIONS,
        val parallelism: Int = DEFAULT_PARALLELISM
    )

    fun generateSalt(length: Int = SALT_LENGTH_BYTES): ByteArray {
        val salt = ByteArray(length)
        secureRandom.nextBytes(salt)
        return salt
    }

    fun generateRandomBytes(length: Int): ByteArray {
        val bytes = ByteArray(length)
        secureRandom.nextBytes(bytes)
        return bytes
    }

    /**
     * Derives a 256-bit key from [password] and [salt] using Argon2id.
     * The caller is responsible for zeroing the returned key array when finished.
     */
    fun deriveKey(password: CharArray, salt: ByteArray, params: KdfParams = KdfParams()): ByteArray {
        require(salt.size >= 16) { "Salt must be at least 16 bytes" }
        require(params.memoryKiB in 8192..MAX_MEMORY_KIB) { "Argon2id memory cost must be between 8192 and $MAX_MEMORY_KIB KiB" }
        require(params.iterations in 1..MAX_ITERATIONS) { "Argon2id iterations must be between 1 and $MAX_ITERATIONS" }
        require(params.parallelism in 1..MAX_PARALLELISM) { "Argon2id parallelism must be between 1 and $MAX_PARALLELISM" }

        val passwordBytes = charsToUtf8Bytes(password)
        return try {
            val argon2Params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withMemoryAsKB(params.memoryKiB)
                .withIterations(params.iterations)
                .withParallelism(params.parallelism)
                .withSalt(salt)
                .build()
            val generator = Argon2BytesGenerator()
            generator.init(argon2Params)
            val key = ByteArray(KEY_LENGTH_BYTES)
            generator.generateBytes(passwordBytes, key, 0, key.size)
            key
        } finally {
            zero(passwordBytes)
        }
    }

    /**
     * Encrypts [plaintext] using AES-256-GCM with a fresh random 12-byte IV and [aad].
     * Output format: MAGIC (4 bytes) || IV (12 bytes) || CIPHERTEXT || TAG (16 bytes).
     */
    fun encrypt(plaintext: ByteArray, key: ByteArray, aad: String): ByteArray {
        require(key.size == KEY_LENGTH_BYTES) { "Key must be 32 bytes (256 bits)" }
        val iv = generateRandomBytes(GCM_IV_LENGTH_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        cipher.updateAAD(aad.toByteArray(StandardCharsets.UTF_8))
        val ciphertext = cipher.doFinal(plaintext)

        val out = ByteArray(ENVELOPE_MAGIC.size + iv.size + ciphertext.size)
        System.arraycopy(ENVELOPE_MAGIC, 0, out, 0, ENVELOPE_MAGIC.size)
        System.arraycopy(iv, 0, out, ENVELOPE_MAGIC.size, iv.size)
        System.arraycopy(ciphertext, 0, out, ENVELOPE_MAGIC.size + iv.size, ciphertext.size)
        return out
    }

    /**
     * Decrypts an envelope produced by [encrypt] and verifies the 128-bit GCM auth tag and [aad].
     * Throws [javax.crypto.AEADBadTagException] if the key, IV, ciphertext, or AAD is wrong/tampered.
     */
    fun decrypt(envelope: ByteArray, key: ByteArray, aad: String): ByteArray {
        return decryptSlice(envelope, 0, envelope.size, key, aad)
    }

    private fun decryptSlice(
        buffer: ByteArray,
        offset: Int,
        length: Int,
        key: ByteArray,
        aad: String
    ): ByteArray {
        require(key.size == KEY_LENGTH_BYTES) { "Key must be 32 bytes (256 bits)" }
        val headerSize = ENVELOPE_MAGIC.size + GCM_IV_LENGTH_BYTES
        val minSize = headerSize + (GCM_TAG_LENGTH_BITS / 8)
        require(length >= minSize && offset >= 0 && offset + length <= buffer.size) {
            "Encrypted payload is truncated or invalid"
        }
        for (i in ENVELOPE_MAGIC.indices) {
            if (buffer[offset + i] != ENVELOPE_MAGIC[i]) {
                throw SecurityException("Invalid vault envelope magic header")
            }
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(GCM_TAG_LENGTH_BITS, buffer, offset + ENVELOPE_MAGIC.size, GCM_IV_LENGTH_BYTES)
        )
        cipher.updateAAD(aad.toByteArray(StandardCharsets.UTF_8))
        return cipher.doFinal(buffer, offset + headerSize, length - headerSize)
    }

    /**
     * Self-contained encrypted backup format (for exporting/importing encrypted backups):
     * - "SBK2" (new): "SBK2" (4) || memoryKiB (4) || iterations (4) || parallelism (4) || salt (64) || AES-GCM envelope
     *   The entire header is authenticated inside the AES-GCM AAD so KDF parameters cannot be tampered.
     * - "SBK1" (legacy v0.4.3): accepted on decrypt with plain [aad] for backward compatibility.
     */
    fun encryptWithPassword(
        plaintext: ByteArray,
        password: CharArray,
        aad: String = "syncubus.backup.v1",
        params: KdfParams = KdfParams()
    ): ByteArray {
        val salt = generateSalt(SALT_LENGTH_BYTES)
        val key = deriveKey(password, salt, params)
        return try {
            val header = ByteBuffer.allocate(BACKUP_HEADER_LENGTH)
            header.put(BACKUP_MAGIC_V2)
            header.putInt(params.memoryKiB)
            header.putInt(params.iterations)
            header.putInt(params.parallelism)
            header.put(salt)
            val headerBytes = header.array()
            val boundAad = "$aad:${bytesToHex(headerBytes)}"
            val envelope = encrypt(plaintext, key, boundAad)
            val out = ByteArray(headerBytes.size + envelope.size)
            System.arraycopy(headerBytes, 0, out, 0, headerBytes.size)
            System.arraycopy(envelope, 0, out, headerBytes.size, envelope.size)
            zero(envelope)
            out
        } finally {
            zero(key)
        }
    }

    private fun hasMagic(data: ByteArray, magic: ByteArray): Boolean {
        if (data.size < magic.size) return false
        for (i in magic.indices) {
            if (data[i] != magic[i]) return false
        }
        return true
    }

    fun isEncryptedBackup(data: ByteArray): Boolean =
        hasMagic(data, BACKUP_MAGIC_V2) || hasMagic(data, BACKUP_MAGIC_V1)

    fun decryptWithPassword(
        backup: ByteArray,
        password: CharArray,
        aad: String = "syncubus.backup.v1"
    ): ByteArray {
        require(backup.size > BACKUP_HEADER_LENGTH) { "Encrypted backup is truncated or invalid" }
        val isV2 = hasMagic(backup, BACKUP_MAGIC_V2)
        val isV1 = !isV2 && hasMagic(backup, BACKUP_MAGIC_V1)
        require(isV2 || isV1) { "Not a Syncubus encrypted backup" }
        val headerBytes = Arrays.copyOfRange(backup, 0, BACKUP_HEADER_LENGTH)
        val buffer = ByteBuffer.wrap(headerBytes)
        val magic = ByteArray(4)
        buffer.get(magic)
        val params = KdfParams(
            memoryKiB = buffer.int,
            iterations = buffer.int,
            parallelism = buffer.int
        )
        val salt = ByteArray(SALT_LENGTH_BYTES)
        buffer.get(salt)

        val key = deriveKey(password, salt, params)
        return try {
            val effectiveAad = if (isV2) "$aad:${bytesToHex(headerBytes)}" else aad
            decryptSlice(backup, BACKUP_HEADER_LENGTH, backup.size - BACKUP_HEADER_LENGTH, key, effectiveAad)
        } finally {
            zero(key)
        }
    }

    /**
     * Atomically writes [data] to [target] via a temporary file + fsync + rename.
     */
    fun writeAtomic(target: File, data: ByteArray) {
        val parent = target.parentFile
        parent?.mkdirs()
        val tempFile = File.createTempFile(target.name, ".tmp", parent)
        try {
            FileOutputStream(tempFile).use { fos ->
                fos.write(data)
                fos.flush()
                fos.fd.sync()
            }
            // On POSIX/Android, renameTo atomically replaces target without leaving a missing-file window
            if (!tempFile.renameTo(target)) {
                val backupFile = File(target.parentFile, "${target.name}.bak")
                var backedUp = false
                try {
                    if (target.exists()) {
                        secureDelete(backupFile)
                        backedUp = target.renameTo(backupFile)
                    }
                    if (!tempFile.renameTo(target)) {
                        FileOutputStream(target).use { fos ->
                            fos.write(data)
                            fos.flush()
                            fos.fd.sync()
                        }
                        secureDelete(tempFile)
                    }
                    if (backedUp) {
                        secureDelete(backupFile)
                    }
                } catch (copyErr: Exception) {
                    if (backedUp && backupFile.exists()) {
                        if (target.exists()) {
                            secureDelete(target)
                        }
                        backupFile.renameTo(target)
                    }
                    throw copyErr
                }
            }
        } catch (e: Exception) {
            if (tempFile.exists()) {
                secureDelete(tempFile)
            }
            throw e
        }
    }

    /**
     * Best-effort overwrite with zeros, fsync, and delete for plaintext secret files.
     * Note: Flash/SSD wear-leveling prevents physical sector overwrite guarantees,
     * which is why sensitive data is kept encrypted whenever the vault is locked.
     */
    @JvmStatic
    fun secureDelete(file: File) {
        if (!file.exists()) {
            return
        }
        try {
            val length = file.length()
            if (length > 0) {
                RandomAccessFile(file, "rw").use { raf ->
                    val zeros = ByteArray(64 * 1024)
                    var remaining = length
                    raf.seek(0)
                    while (remaining > 0) {
                        val chunk = minOf(remaining, zeros.size.toLong()).toInt()
                        raf.write(zeros, 0, chunk)
                        remaining -= chunk
                    }
                    raf.fd.sync()
                }
            }
        } catch (_: Exception) {
        } finally {
            file.delete()
        }
    }

    fun zero(bytes: ByteArray?) {
        if (bytes != null) {
            Arrays.fill(bytes, 0.toByte())
        }
    }

    fun zero(chars: CharArray?) {
        if (chars != null) {
            Arrays.fill(chars, '\u0000')
        }
    }

    fun bytesToHex(bytes: ByteArray): String {
        val hexChars = "0123456789abcdef"
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = hexChars[v ushr 4]
            out[i * 2 + 1] = hexChars[v and 0x0F]
        }
        return String(out)
    }

    fun hexToBytes(hex: String): ByteArray {
        require(hex.length % 2 == 0) { "Hex string must have even length" }
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = hex[i * 2].digitToInt(16)
            val lo = hex[i * 2 + 1].digitToInt(16)
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    /**
     * Returns a 0..3 password strength score for UI feedback (Weak / Fair / Strong / Very Strong).
     */
    fun estimatePasswordStrength(password: CharArray): Int {
        if (password.size < 8) return 0
        var categories = 0
        if (password.any { it.isLowerCase() }) categories++
        if (password.any { it.isUpperCase() }) categories++
        if (password.any { it.isDigit() }) categories++
        if (password.any { !it.isLetterOrDigit() }) categories++
        return when {
            password.size >= 16 && categories >= 3 -> 3
            password.size >= 12 && categories >= 3 -> 2
            password.size >= 10 && categories >= 2 -> 2
            password.size >= 8 && categories >= 2 -> 1
            else -> 0
        }
    }

    private fun charsToUtf8Bytes(chars: CharArray): ByteArray {
        val byteBuffer = StandardCharsets.UTF_8.encode(java.nio.CharBuffer.wrap(chars))
        val bytes = ByteArray(byteBuffer.remaining())
        byteBuffer.get(bytes)
        if (byteBuffer.hasArray()) {
            zero(byteBuffer.array())
        }
        return bytes
    }
}
