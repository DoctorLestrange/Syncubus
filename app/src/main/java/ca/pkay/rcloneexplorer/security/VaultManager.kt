package ca.pkay.rcloneexplorer.security

import android.content.Context
import android.content.Intent
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Database.json.Exporter
import ca.pkay.rcloneexplorer.Database.json.Importer
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Services.RcdService
import ca.pkay.rcloneexplorer.Services.StreamingService
import ca.pkay.rcloneexplorer.Services.ThumbnailsLoadingService
import ca.pkay.rcloneexplorer.util.FLog
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * Manages the Syncubus password vault lifecycle.
 *
 * Security invariants:
 * - Neither the master password, nor any password hash, nor the derived key is ever persisted.
 * - Only `vault_meta.json` (version, KDF parameters, 64-byte random salt) is stored in plaintext.
 * - Password verification happens via AES-256-GCM authenticated decryption of `vault_secrets.enc`.
 * - While locked, `rclone.conf`, tasks/triggers, and sensitive preferences exist only as
 *   AES-256-GCM ciphertext inside `filesDir/vault/`.
 * - On lock (or app crash recovery), plaintext `rclone.conf` is zero-wiped and deleted,
 *   and the in-memory master key is explicitly zeroed.
 */
object VaultManager {

    private const val VAULT_DIR_NAME = "vault"
    private const val META_FILE = "vault_meta.json"
    private const val SECRETS_FILE = "vault_secrets.enc"
    private const val TASKS_FILE = "vault_tasks.enc"
    private const val PREFS_FILE = "vault_prefs.enc"
    private const val RCLONE_CONF_ENC_FILE = "rclone.conf.enc"
    private const val RCLONE_CONF_FILE = "rclone.conf"

    private const val AAD_SECRETS = "syncubus.vault.v1:secrets"
    private const val AAD_TASKS = "syncubus.vault.v1:tasks"
    private const val AAD_PREFS = "syncubus.vault.v1:prefs"
    private const val AAD_RCLONE_CONF = "syncubus.vault.v1:rclone.conf"

    private const val VERIFY_MAGIC = "SYNCUBUS_VAULT_OK_V1"

    const val PREF_AUTOLOCK_TIMEOUT_MS = "pref_vault_autolock_timeout_ms"
    const val PREF_FLAG_SECURE = "pref_vault_flag_secure"
    const val DEFAULT_AUTOLOCK_TIMEOUT_MS = 5 * 60 * 1000L // 5 minutes

    @Volatile
    private var masterKey: ByteArray? = null

    @Volatile
    private var failedAttempts: Int = 0

    @Volatile
    private var nextAllowedAttemptAtMs: Long = 0L

    /** Temporarily pauses immediate auto-lock while an OAuth Custom Tab or document picker is open. */
    @Volatile
    @JvmField
    var isExternalFlowActive: Boolean = false

    private const val TAG = "VaultManager"

    private fun vaultDir(context: Context): File = File(context.applicationContext.filesDir, VAULT_DIR_NAME)
    private fun metaFile(context: Context): File = File(vaultDir(context), META_FILE)
    private fun secretsFile(context: Context): File = File(vaultDir(context), SECRETS_FILE)
    private fun tasksFile(context: Context): File = File(vaultDir(context), TASKS_FILE)
    private fun prefsFile(context: Context): File = File(vaultDir(context), PREFS_FILE)
    private fun rcloneConfEncFile(context: Context): File = File(vaultDir(context), RCLONE_CONF_ENC_FILE)
    private fun rcloneConfFile(context: Context): File = File(context.applicationContext.filesDir, RCLONE_CONF_FILE)

    @JvmStatic
    fun isVaultEnabled(context: Context): Boolean {
        return metaFile(context).exists() && secretsFile(context).exists()
    }

    @JvmStatic
    fun isUnlocked(): Boolean = masterKey != null

    @JvmStatic
    fun isLocked(context: Context): Boolean = isVaultEnabled(context) && !isUnlocked()

    @JvmStatic
    fun getRemainingBackoffSeconds(): Int {
        val diff = nextAllowedAttemptAtMs - System.currentTimeMillis()
        return if (diff > 0) ((diff + 999) / 1000).toInt() else 0
    }

    @JvmStatic
    fun getAutoLockTimeoutMs(context: Context): Long {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        return prefs.getString(PREF_AUTOLOCK_TIMEOUT_MS, DEFAULT_AUTOLOCK_TIMEOUT_MS.toString())
            ?.toLongOrNull() ?: DEFAULT_AUTOLOCK_TIMEOUT_MS
    }

    @JvmStatic
    fun isFlagSecureEnabled(context: Context): Boolean {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        return prefs.getBoolean(PREF_FLAG_SECURE, false)
    }

    /**
     * Deletes any leftover plaintext rclone.conf if the app was killed/crashed while unlocked.
     * Safe to call on Application.onCreate().
     */
    @JvmStatic
    @Synchronized
    fun wipeOrphanedPlaintextIfLocked(context: Context) {
        if (isVaultEnabled(context) && !isUnlocked()) {
            val plainConf = rcloneConfFile(context)
            if (plainConf.exists()) {
                FLog.w(TAG, "wipeOrphanedPlaintextIfLocked: orphaned plaintext rclone.conf found (previous process ended while unlocked)")
                VaultCrypto.secureDelete(plainConf)
            }
            // Also wipe plaintext SQLite rows if encrypted vault_tasks.enc exists
            if (tasksFile(context).exists()) {
                try {
                    DatabaseHandler(context.applicationContext).deleteEveryting()
                } catch (_: Exception) {
                }
            }
            // Remove any leftover staged rekey/backup files from an interrupted password change
            vaultDir(context).listFiles { f -> f.name.endsWith(".rekey") || f.name.endsWith(".old") }?.forEach {
                VaultCrypto.secureDelete(it)
            }
        }
    }

    /**
     * Enables the password vault, encrypting rclone.conf, tasks/triggers, and sensitive preferences.
     * Writes `vault_meta.json` LAST so an interrupted setup never strands the user.
     */
    @JvmStatic
    @Synchronized
    fun setupVault(context: Context, password: CharArray) {
        val appCtx = context.applicationContext
        require(password.size >= 8) { "Password must be at least 8 characters" }
        check(!isVaultEnabled(appCtx)) { "Vault is already enabled" }

        val dir = vaultDir(appCtx)
        dir.mkdirs()

        val salt = VaultCrypto.generateSalt(VaultCrypto.SALT_LENGTH_BYTES)
        val params = VaultCrypto.KdfParams()
        val key = VaultCrypto.deriveKey(password, salt, params)

        try {
            // 1. Verification envelope (no password hash stored anywhere)
            val secretsJson = JSONObject().apply {
                put("magic", VERIFY_MAGIC)
                put("createdAt", System.currentTimeMillis())
            }
            val secretsEnc = VaultCrypto.encrypt(
                secretsJson.toString().toByteArray(StandardCharsets.UTF_8),
                key,
                AAD_SECRETS
            )
            VaultCrypto.writeAtomic(secretsFile(appCtx), secretsEnc)

            // 2. Encrypt current tasks & triggers
            val tasksJson = Exporter.create(appCtx)
            val tasksEnc = VaultCrypto.encrypt(
                tasksJson.toByteArray(StandardCharsets.UTF_8),
                key,
                AAD_TASKS
            )
            VaultCrypto.writeAtomic(tasksFile(appCtx), tasksEnc)

            // 3. Encrypt sensitive preferences (proxy credentials)
            val prefsJson = extractSensitivePrefs(appCtx)
            val prefsEnc = VaultCrypto.encrypt(
                prefsJson.toString().toByteArray(StandardCharsets.UTF_8),
                key,
                AAD_PREFS
            )
            VaultCrypto.writeAtomic(prefsFile(appCtx), prefsEnc)

            // 4. Encrypt rclone.conf if it exists
            val plainConf = rcloneConfFile(appCtx)
            if (plainConf.exists()) {
                val confBytes = plainConf.readBytes()
                val confEnc = VaultCrypto.encrypt(confBytes, key, AAD_RCLONE_CONF)
                VaultCrypto.zero(confBytes)
                VaultCrypto.writeAtomic(rcloneConfEncFile(appCtx), confEnc)
            }

            // 5. Commit vault metadata LAST (ONLY salt & KDF params — no password/hash/key)
            val meta = JSONObject().apply {
                put("version", VaultCrypto.VAULT_FORMAT_VERSION)
                put("kdf", "argon2id")
                put("memoryKiB", params.memoryKiB)
                put("iterations", params.iterations)
                put("parallelism", params.parallelism)
                put("saltHex", VaultCrypto.bytesToHex(salt))
            }
            VaultCrypto.writeAtomic(metaFile(appCtx), meta.toString().toByteArray(StandardCharsets.UTF_8))

            // 6. Activate unlocked session
            VaultCrypto.zero(masterKey)
            masterKey = key
            failedAttempts = 0
            nextAllowedAttemptAtMs = 0L
        } catch (e: Exception) {
            VaultCrypto.zero(key)
            // Roll back partial vault directory if metadata wasn't written yet
            if (!metaFile(appCtx).exists()) {
                dir.listFiles()?.forEach { VaultCrypto.secureDelete(it) }
                dir.delete()
            }
            throw e
        }
    }

    /**
     * Attempts to unlock the vault with [password].
     * Returns true on success; false on wrong password, backoff window, or tampered vault.
     */
    @JvmStatic
    @Synchronized
    fun unlock(context: Context, password: CharArray): Boolean {
        val appCtx = context.applicationContext
        if (!isVaultEnabled(appCtx)) {
            return true
        }
        if (System.currentTimeMillis() < nextAllowedAttemptAtMs) {
            return false
        }

        val (salt, params) = readMeta(appCtx) ?: return false
        val candidateKey = VaultCrypto.deriveKey(password, salt, params)
        return try {
            val secretsPlain = VaultCrypto.decrypt(secretsFile(appCtx).readBytes(), candidateKey, AAD_SECRETS)
            val secretsJson = JSONObject(String(secretsPlain, StandardCharsets.UTF_8))
            VaultCrypto.zero(secretsPlain)
            if (secretsJson.optString("magic") != VERIFY_MAGIC) {
                throw SecurityException("Vault verification marker mismatch")
            }

            // Decrypt rclone.conf back to app-private filesDir while session is active
            val confEncFile = rcloneConfEncFile(appCtx)
            if (confEncFile.exists()) {
                val confBytes = VaultCrypto.decrypt(confEncFile.readBytes(), candidateKey, AAD_RCLONE_CONF)
                try {
                    VaultCrypto.writeAtomic(rcloneConfFile(appCtx), confBytes)
                } finally {
                    VaultCrypto.zero(confBytes)
                }
            }

            // Restore tasks/triggers into runtime DB if encrypted snapshot exists
            val tFile = tasksFile(appCtx)
            if (tFile.exists()) {
                val tasksBytes = VaultCrypto.decrypt(tFile.readBytes(), candidateKey, AAD_TASKS)
                try {
                    Importer.importJson(String(tasksBytes, StandardCharsets.UTF_8), appCtx)
                } finally {
                    VaultCrypto.zero(tasksBytes)
                }
            }

            // Restore sensitive preferences while unlocked
            val pFile = prefsFile(appCtx)
            if (pFile.exists()) {
                val prefsBytes = VaultCrypto.decrypt(pFile.readBytes(), candidateKey, AAD_PREFS)
                try {
                    restoreSensitivePrefs(appCtx, JSONObject(String(prefsBytes, StandardCharsets.UTF_8)))
                } finally {
                    VaultCrypto.zero(prefsBytes)
                }
            }

            VaultCrypto.zero(masterKey)
            masterKey = candidateKey
            failedAttempts = 0
            nextAllowedAttemptAtMs = 0L
            true
        } catch (_: OutOfMemoryError) {
            VaultCrypto.zero(candidateKey)
            false
        } catch (_: Exception) {
            VaultCrypto.zero(candidateKey)
            recordFailedAttempt()
            false
        }
    }

    /**
     * Re-encrypts current unlocked `rclone.conf` into `vault/rclone.conf.enc`.
     * Call after creating/editing/deleting remotes or importing configs.
     */
    @JvmStatic
    @Synchronized
    fun syncRcloneConfToVault(context: Context) {
        val appCtx = context.applicationContext
        val key = masterKey ?: return
        if (!isVaultEnabled(appCtx)) return
        val plainConf = rcloneConfFile(appCtx)
        if (plainConf.exists()) {
            val confBytes = plainConf.readBytes()
            try {
                val enc = VaultCrypto.encrypt(confBytes, key, AAD_RCLONE_CONF)
                VaultCrypto.writeAtomic(rcloneConfEncFile(appCtx), enc)
            } finally {
                VaultCrypto.zero(confBytes)
            }
        } else {
            val encFile = rcloneConfEncFile(appCtx)
            if (encFile.exists()) {
                VaultCrypto.secureDelete(encFile)
            }
        }
    }

    /**
     * Re-encrypts current unlocked tasks & triggers into `vault/vault_tasks.enc`.
     */
    @JvmStatic
    @Synchronized
    fun syncTasksToVault(context: Context): Boolean {
        val appCtx = context.applicationContext
        val key = masterKey ?: return false
        if (!isVaultEnabled(appCtx)) return false
        return try {
            val tasksJson = Exporter.create(appCtx)
            val bytes = tasksJson.toByteArray(StandardCharsets.UTF_8)
            try {
                VaultCrypto.writeAtomic(tasksFile(appCtx), VaultCrypto.encrypt(bytes, key, AAD_TASKS))
            } finally {
                VaultCrypto.zero(bytes)
            }
            true
        } catch (e: Exception) {
            FLog.e(TAG, "syncTasksToVault failed", e)
            false
        }
    }

    /**
     * Re-encrypts sensitive preferences into `vault/vault_prefs.enc`.
     */
    @JvmStatic
    @Synchronized
    fun syncPrefsToVault(context: Context) {
        val appCtx = context.applicationContext
        val key = masterKey ?: return
        if (!isVaultEnabled(appCtx)) return
        val json = extractSensitivePrefs(appCtx)
        val bytes = json.toString().toByteArray(StandardCharsets.UTF_8)
        try {
            VaultCrypto.writeAtomic(prefsFile(appCtx), VaultCrypto.encrypt(bytes, key, AAD_PREFS))
        } finally {
            VaultCrypto.zero(bytes)
        }
    }

    /**
     * Locks the vault: saves any updated plaintext data back into encrypted envelopes,
     * securely wipes plaintext copies on disk, and zeroes the in-memory master key.
     */
    @JvmStatic
    @JvmOverloads
    @Synchronized
    fun lock(context: Context, reason: String = "manual") {
        val appCtx = context.applicationContext
        if (!isVaultEnabled(appCtx)) {
            return
        }
        FLog.w(TAG, "Vault locked (reason=%s)", reason)
        isExternalFlowActive = false

        // Stop services that hold live access to rclone.conf / remotes
        try {
            appCtx.stopService(Intent(appCtx, RcdService::class.java))
            appCtx.stopService(Intent(appCtx, StreamingService::class.java))
            appCtx.stopService(Intent(appCtx, ThumbnailsLoadingService::class.java))
        } catch (_: Exception) {
        }

        var syncSucceeded = true
        if (masterKey != null) {
            try {
                syncRcloneConfToVault(appCtx)
                if (!syncTasksToVault(appCtx)) {
                    syncSucceeded = false
                }
                syncPrefsToVault(appCtx)
            } catch (e: Exception) {
                FLog.e(TAG, "lock: failed to sync unlocked state to vault; aborting plaintext wipe to prevent data loss", e)
                syncSucceeded = false
            }
        }
        if (syncSucceeded) {
            // Wipe plaintext rclone.conf, DB rows, and sensitive pref keys from disk
            VaultCrypto.secureDelete(rcloneConfFile(appCtx))
            try {
                DatabaseHandler(appCtx).deleteEveryting()
            } catch (_: Exception) {
            }
            clearSensitivePrefs(appCtx)
        }
        VaultCrypto.zero(masterKey)
        masterKey = null
    }

    /**
     * Changes the vault password by generating a brand-new 64-byte salt and re-encrypting all envelopes.
     * Stages every new envelope to `*.rekey` files before swapping them into place so a mid-write
     * failure or crash cannot leave the vault partially encrypted with two different keys.
     */
    @JvmStatic
    @Synchronized
    fun changePassword(context: Context, currentPassword: CharArray, newPassword: CharArray): Boolean {
        val appCtx = context.applicationContext
        require(newPassword.size >= 8) { "New password must be at least 8 characters" }
        val oldKey = masterKey ?: return false
        if (!verifyPassword(appCtx, currentPassword)) {
            return false
        }
        // Ensure latest plaintext state is persisted into envelopes first
        syncRcloneConfToVault(appCtx)
        syncTasksToVault(appCtx)
        syncPrefsToVault(appCtx)

        val newSalt = VaultCrypto.generateSalt(VaultCrypto.SALT_LENGTH_BYTES)
        val params = VaultCrypto.KdfParams()
        val newKey = VaultCrypto.deriveKey(newPassword, newSalt, params)
        val stagedPairs = mutableListOf<Pair<File, File>>()

        return try {
            val dir = vaultDir(appCtx)
            val secretsPlain = VaultCrypto.decrypt(secretsFile(appCtx).readBytes(), oldKey, AAD_SECRETS)
            val stagedSecrets = File(dir, "$SECRETS_FILE.rekey")
            try {
                VaultCrypto.writeAtomic(stagedSecrets, VaultCrypto.encrypt(secretsPlain, newKey, AAD_SECRETS))
            } finally {
                VaultCrypto.zero(secretsPlain)
            }
            stagedPairs.add(stagedSecrets to secretsFile(appCtx))

            stageReencryptIfPresent(tasksFile(appCtx), oldKey, newKey, AAD_TASKS, stagedPairs)
            stageReencryptIfPresent(prefsFile(appCtx), oldKey, newKey, AAD_PREFS, stagedPairs)
            stageReencryptIfPresent(rcloneConfEncFile(appCtx), oldKey, newKey, AAD_RCLONE_CONF, stagedPairs)

            val meta = JSONObject().apply {
                put("version", VaultCrypto.VAULT_FORMAT_VERSION)
                put("kdf", "argon2id")
                put("memoryKiB", params.memoryKiB)
                put("iterations", params.iterations)
                put("parallelism", params.parallelism)
                put("saltHex", VaultCrypto.bytesToHex(newSalt))
            }
            val stagedMeta = File(dir, "$META_FILE.rekey")
            VaultCrypto.writeAtomic(stagedMeta, meta.toString().toByteArray(StandardCharsets.UTF_8))
            stagedPairs.add(stagedMeta to metaFile(appCtx))

            // All new envelopes are encrypted and fsynced on disk; back up old files before swapping
            // so a mid-swap failure can roll back cleanly without bricking the vault.
            val swapped = mutableListOf<Pair<File, File>>()
            try {
                for ((staged, target) in stagedPairs) {
                    val backup = File(dir, "${target.name}.old")
                    if (target.exists()) {
                        VaultCrypto.writeAtomic(backup, target.readBytes())
                        swapped.add(backup to target)
                    }
                    VaultCrypto.writeAtomic(target, staged.readBytes())
                }
                for ((staged, _) in stagedPairs) {
                    VaultCrypto.secureDelete(staged)
                }
                for ((backup, _) in swapped) {
                    VaultCrypto.secureDelete(backup)
                }
            } catch (swapErr: Exception) {
                for ((backup, target) in swapped) {
                    if (backup.exists()) {
                        try {
                            VaultCrypto.writeAtomic(target, backup.readBytes())
                            VaultCrypto.secureDelete(backup)
                        } catch (_: Exception) {
                        }
                    }
                }
                throw swapErr
            }

            VaultCrypto.zero(masterKey)
            masterKey = newKey
            failedAttempts = 0
            nextAllowedAttemptAtMs = 0L
            true
        } catch (_: Exception) {
            for ((staged, _) in stagedPairs) {
                if (staged.exists()) {
                    VaultCrypto.secureDelete(staged)
                }
            }
            VaultCrypto.zero(newKey)
            false
        }
    }

    /**
     * Disables the password vault after verifying [currentPassword], restoring plaintext storage.
     */
    @JvmStatic
    @Synchronized
    fun disableVault(context: Context, currentPassword: CharArray): Boolean {
        val appCtx = context.applicationContext
        val key = masterKey ?: return false
        if (!verifyPassword(appCtx, currentPassword)) {
            return false
        }
        return try {
            // Ensure current unlocked state is preserved before deleting vault files
            val confEnc = rcloneConfEncFile(appCtx)
            if (confEnc.exists() && !rcloneConfFile(appCtx).exists()) {
                val confBytes = VaultCrypto.decrypt(confEnc.readBytes(), key, AAD_RCLONE_CONF)
                try {
                    VaultCrypto.writeAtomic(rcloneConfFile(appCtx), confBytes)
                } finally {
                    VaultCrypto.zero(confBytes)
                }
            }
            vaultDir(appCtx).listFiles()?.forEach { VaultCrypto.secureDelete(it) }
            vaultDir(appCtx).delete()
            VaultCrypto.zero(masterKey)
            masterKey = null
            failedAttempts = 0
            nextAllowedAttemptAtMs = 0L
            true
        } catch (_: Exception) {
            false
        }
    }

    @JvmStatic
    @Synchronized
    fun verifyPassword(context: Context, password: CharArray): Boolean {
        val appCtx = context.applicationContext
        if (System.currentTimeMillis() < nextAllowedAttemptAtMs) {
            return false
        }
        val (salt, params) = readMeta(appCtx) ?: return false
        val candidate = try {
            VaultCrypto.deriveKey(password, salt, params)
        } catch (_: OutOfMemoryError) {
            return false
        }
        return try {
            val plain = VaultCrypto.decrypt(secretsFile(appCtx).readBytes(), candidate, AAD_SECRETS)
            val json = JSONObject(String(plain, StandardCharsets.UTF_8))
            VaultCrypto.zero(plain)
            val ok = json.optString("magic") == VERIFY_MAGIC
            if (ok) {
                failedAttempts = 0
                nextAllowedAttemptAtMs = 0L
            } else {
                recordFailedAttempt()
            }
            ok
        } catch (_: Exception) {
            recordFailedAttempt()
            false
        } finally {
            VaultCrypto.zero(candidate)
        }
    }

    private fun recordFailedAttempt() {
        failedAttempts++
        val backoffMs = minOf(30_000L, 1000L shl (failedAttempts - 1).coerceAtMost(5))
        nextAllowedAttemptAtMs = System.currentTimeMillis() + backoffMs
    }

    private fun stageReencryptIfPresent(
        file: File,
        oldKey: ByteArray,
        newKey: ByteArray,
        aad: String,
        stagedPairs: MutableList<Pair<File, File>>
    ) {
        if (!file.exists()) return
        val plain = VaultCrypto.decrypt(file.readBytes(), oldKey, aad)
        val staged = File(file.parentFile, "${file.name}.rekey")
        try {
            VaultCrypto.writeAtomic(staged, VaultCrypto.encrypt(plain, newKey, aad))
            stagedPairs.add(staged to file)
        } finally {
            VaultCrypto.zero(plain)
        }
    }

    private fun readMeta(context: Context): Pair<ByteArray, VaultCrypto.KdfParams>? {
        return try {
            val json = JSONObject(String(metaFile(context).readBytes(), StandardCharsets.UTF_8))
            val salt = VaultCrypto.hexToBytes(json.getString("saltHex"))
            val params = VaultCrypto.KdfParams(
                memoryKiB = json.getInt("memoryKiB"),
                iterations = json.getInt("iterations"),
                parallelism = json.getInt("parallelism")
            )
            Pair(salt, params)
        } catch (_: Exception) {
            null
        }
    }

    private fun extractSensitivePrefs(context: Context): JSONObject {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        return JSONObject().apply {
            put("proxyUser", prefs.getString(context.getString(R.string.pref_key_proxy_username), "") ?: "")
            put("proxyPass", prefs.getString(context.getString(R.string.pref_key_proxy_password), "") ?: "")
        }
    }

    private fun restoreSensitivePrefs(context: Context, json: JSONObject) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        prefs.edit()
            .putString(context.getString(R.string.pref_key_proxy_username), json.optString("proxyUser", ""))
            .putString(context.getString(R.string.pref_key_proxy_password), json.optString("proxyPass", ""))
            .commit()
    }

    private fun clearSensitivePrefs(context: Context) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        prefs.edit()
            .remove(context.getString(R.string.pref_key_proxy_username))
            .remove(context.getString(R.string.pref_key_proxy_password))
            .commit()
    }
}
