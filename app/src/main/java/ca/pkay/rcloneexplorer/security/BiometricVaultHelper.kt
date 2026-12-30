package ca.pkay.rcloneexplorer.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.util.FLog
import java.io.File
import java.security.InvalidAlgorithmParameterException
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Manages the Android Keystore-backed AES-256-GCM key used for optional biometric vault unlock.
 *
 * Security properties:
 * - Uses only [BiometricManager.Authenticators.BIOMETRIC_STRONG] (Class 3 biometrics).
 * - Requires per-use biometric authentication via [androidx.biometric.BiometricPrompt.CryptoObject].
 * - Invalidates the key automatically if new biometrics are enrolled on the device (API 24+).
 * - Wraps the 32-byte vault master key (never the user's password) with AAD bound to the vault salt.
 * - Falls back cleanly to master password unlock on any cancellation, lockout, invalidation, or error.
 */
object BiometricVaultHelper {

    private const val TAG = "BiometricVaultHelper"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "syncubus_vault_biometric_key_v1"
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val VAULT_DIR_NAME = "vault"
    private const val BIO_ENVELOPE_FILE = "vault_bio.enc"
    private const val MAX_BIO_ENVELOPE_BYTES = 16 * 1024L
    const val PREF_BIOMETRIC_UNLOCK = "pref_vault_biometric_unlock"

    enum class Availability {
        AVAILABLE,
        NO_HARDWARE,
        HARDWARE_UNAVAILABLE,
        NONE_ENROLLED,
        UNSUPPORTED
    }

    sealed class DecryptCipherResult {
        data class Ready(val cipher: Cipher) : DecryptCipherResult()
        object Invalidated : DecryptCipherResult()
        object Unavailable : DecryptCipherResult()
    }

    private fun bioFile(context: Context): File {
        val vaultDir = File(context.applicationContext.filesDir, VAULT_DIR_NAME)
        return File(vaultDir, BIO_ENVELOPE_FILE)
    }

    @JvmStatic
    fun checkAvailability(context: Context): Availability {
        val appCtx = context.applicationContext
        val status = try {
            BiometricManager.from(appCtx).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        } catch (e: Exception) {
            FLog.e(TAG, "Failed to query biometric availability", e)
            return Availability.UNSUPPORTED
        }
        return when (status) {
            BiometricManager.BIOMETRIC_SUCCESS -> Availability.AVAILABLE
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> Availability.NO_HARDWARE
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> Availability.HARDWARE_UNAVAILABLE
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> Availability.NONE_ENROLLED
            BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED,
            BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED -> Availability.UNSUPPORTED
            else -> Availability.UNSUPPORTED
        }
    }

    @JvmStatic
    fun isPreferenceEnabled(context: Context): Boolean {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        return prefs.getBoolean(PREF_BIOMETRIC_UNLOCK, false)
    }

    @JvmStatic
    fun hasEnrollmentFile(context: Context): Boolean = bioFile(context).exists()

    @JvmStatic
    fun isUsable(context: Context): Boolean {
        val appCtx = context.applicationContext
        if (!isPreferenceEnabled(appCtx) || !hasEnrollmentFile(appCtx)) {
            return false
        }
        if (checkAvailability(appCtx) != Availability.AVAILABLE) {
            return false
        }
        return try {
            val file = bioFile(appCtx)
            if (file.length() > MAX_BIO_ENVELOPE_BYTES) {
                clearBiometricData(appCtx)
                return false
            }
            val parsed = BiometricVaultEnvelope.decode(file.readBytes())
            val key = getExistingKey() ?: return false
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(VaultCrypto.GCM_TAG_LENGTH_BITS, parsed.iv))
            true
        } catch (_: KeyPermanentlyInvalidatedException) {
            FLog.w(TAG, "Biometric key invalidated; clearing enrollment")
            clearBiometricData(appCtx)
            false
        } catch (_: UnrecoverableKeyException) {
            FLog.w(TAG, "Biometric key unrecoverable; clearing enrollment")
            clearBiometricData(appCtx)
            false
        } catch (e: Exception) {
            FLog.w(TAG, "Biometric key check failed", e)
            false
        }
    }

    @JvmStatic
    fun cleanupPendingEnrollmentKey() {
        deleteKeySilently()
    }

    /**
     * Generates a fresh hardware-backed biometric key and initializes a Cipher for ENCRYPT_MODE
     * to be passed to [androidx.biometric.BiometricPrompt.CryptoObject].
     */
    @JvmStatic
    fun createEncryptCipher(): Cipher? {
        return try {
            deleteKeySilently()
            val key = generateKey()
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher
        } catch (e: Exception) {
            FLog.e(TAG, "Failed to create biometric encrypt cipher", e)
            deleteKeySilently()
            null
        }
    }

    /**
     * Initializes a Cipher for DECRYPT_MODE using the stored IV from `vault_bio.enc`.
     * Distinguishes permanent invalidation (e.g. new fingerprint enrolled) from transient errors.
     */
    @JvmStatic
    fun createDecryptCipher(context: Context): DecryptCipherResult {
        val appCtx = context.applicationContext
        val file = bioFile(appCtx)
        if (!file.exists()) {
            return DecryptCipherResult.Invalidated
        }
        val parsed = try {
            if (file.length() > MAX_BIO_ENVELOPE_BYTES) {
                throw SecurityException("Biometric envelope exceeds max allowed size")
            }
            BiometricVaultEnvelope.decode(file.readBytes())
        } catch (e: Exception) {
            FLog.w(TAG, "Corrupted biometric envelope; clearing", e)
            clearBiometricData(appCtx)
            return DecryptCipherResult.Invalidated
        }
        val key = try {
            getExistingKey()
        } catch (e: Exception) {
            FLog.w(TAG, "Failed to load biometric keystore key", e)
            return DecryptCipherResult.Unavailable
        } ?: return DecryptCipherResult.Invalidated

        return try {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            val spec = GCMParameterSpec(VaultCrypto.GCM_TAG_LENGTH_BITS, parsed.iv)
            cipher.init(Cipher.DECRYPT_MODE, key, spec)
            DecryptCipherResult.Ready(cipher)
        } catch (e: KeyPermanentlyInvalidatedException) {
            FLog.w(TAG, "Biometric key permanently invalidated (biometrics changed)")
            DecryptCipherResult.Invalidated
        } catch (e: UnrecoverableKeyException) {
            FLog.w(TAG, "Biometric key unrecoverable", e)
            DecryptCipherResult.Invalidated
        } catch (e: InvalidKeyException) {
            FLog.w(TAG, "Biometric key invalid", e)
            DecryptCipherResult.Invalidated
        } catch (e: InvalidAlgorithmParameterException) {
            FLog.w(TAG, "Invalid GCM parameter for biometric key", e)
            DecryptCipherResult.Invalidated
        } catch (e: KeyStoreException) {
            FLog.e(TAG, "Keystore error initializing biometric decrypt cipher", e)
            DecryptCipherResult.Unavailable
        } catch (e: ProviderException) {
            FLog.e(TAG, "Provider error initializing biometric decrypt cipher", e)
            DecryptCipherResult.Unavailable
        } catch (e: Exception) {
            FLog.e(TAG, "Unexpected error initializing biometric decrypt cipher", e)
            DecryptCipherResult.Unavailable
        }
    }

    /**
     * Encrypts [masterKey] using the biometric-authenticated [cipher] and saves it to `vault_bio.enc`.
     */
    @JvmStatic
    fun sealAndSave(context: Context, cipher: Cipher, masterKey: ByteArray, saltHex: String): Boolean {
        val appCtx = context.applicationContext
        return try {
            require(masterKey.size == VaultCrypto.KEY_LENGTH_BYTES) {
                "Vault master key must be ${VaultCrypto.KEY_LENGTH_BYTES} bytes"
            }
            val iv = cipher.iv ?: return false
            cipher.updateAAD(BiometricVaultEnvelope.buildAad(saltHex))
            val ciphertext = cipher.doFinal(masterKey)
            val envelope = BiometricVaultEnvelope.encode(iv, ciphertext)
            VaultCrypto.writeAtomic(bioFile(appCtx), envelope)
            setPreferenceEnabled(appCtx, true)
            true
        } catch (e: Exception) {
            FLog.e(TAG, "Failed to seal master key for biometric unlock", e)
            clearBiometricData(appCtx)
            false
        }
    }

    /**
     * Decrypts and returns the 32-byte vault master key using the biometric-authenticated [cipher].
     * Caller is responsible for zeroing the returned array.
     */
    @JvmStatic
    fun unseal(context: Context, cipher: Cipher, saltHex: String): ByteArray? {
        val appCtx = context.applicationContext
        val file = bioFile(appCtx)
        if (!file.exists()) {
            return null
        }
        if (file.length() > MAX_BIO_ENVELOPE_BYTES) {
            throw SecurityException("Biometric envelope exceeds max allowed size")
        }
        val parsed = BiometricVaultEnvelope.decode(file.readBytes())
        cipher.updateAAD(BiometricVaultEnvelope.buildAad(saltHex))
        val key = cipher.doFinal(parsed.ciphertext)
        if (key.size != VaultCrypto.KEY_LENGTH_BYTES) {
            VaultCrypto.zero(key)
            throw SecurityException("Unsealed vault key has invalid length")
        }
        return key
    }

    /**
     * Securely deletes `vault_bio.enc`, deletes the Android Keystore key, and clears the preference.
     */
    @JvmStatic
    fun clearBiometricData(context: Context) {
        val appCtx = context.applicationContext
        try {
            VaultCrypto.secureDelete(bioFile(appCtx))
        } catch (_: Exception) {
        }
        deleteKeySilently()
        setPreferenceEnabled(appCtx, false)
    }

    private fun setPreferenceEnabled(context: Context, enabled: Boolean) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        prefs.edit().putBoolean(PREF_BIOMETRIC_UNLOCK, enabled).commit()
    }

    private fun loadKeyStore(): KeyStore {
        return KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    }

    private fun getExistingKey(): SecretKey? {
        val keyStore = loadKeyStore()
        if (!keyStore.containsAlias(KEY_ALIAS)) {
            return null
        }
        return keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun generateKey(): SecretKey {
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val builder = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setRandomizedEncryptionRequired(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            builder.setInvalidatedByBiometricEnrollment(true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }

        keyGenerator.init(builder.build())
        return keyGenerator.generateKey()
    }

    private fun deleteKeySilently() {
        try {
            val keyStore = loadKeyStore()
            if (keyStore.containsAlias(KEY_ALIAS)) {
                keyStore.deleteEntry(KEY_ALIAS)
            }
        } catch (_: Exception) {
        }
    }
}
