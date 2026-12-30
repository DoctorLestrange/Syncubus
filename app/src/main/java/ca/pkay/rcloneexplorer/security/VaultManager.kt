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
import ca.pkay.rcloneexplorer.Services.SyncService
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
    private const val REKEY_JOURNAL_FILE = "vault_rekey.journal"
    private const val BACKOFF_PREFS_NAME = "syncubus_vault_backoff"
    private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
    private const val KEY_NEXT_ATTEMPT_MS = "next_attempt_ms"
    private const val KEY_NEXT_ATTEMPT_ELAPSED_MS = "next_attempt_elapsed_ms"
    private const val KEY_BACKOFF_BOOT_COUNT = "backoff_boot_count"
    private const val KEY_LOCK_SYNC_FAILED = "lock_sync_failed"
    private const val LOCK_SYNC_NOTIFICATION_ID = 49101
    private const val MAX_ENVELOPE_BYTES = 16 * 1024 * 1024 // 16 MiB cap for vault envelopes
    private const val MAX_META_BYTES = 64 * 1024 // 64 KiB cap for vault_meta.json

    private const val AAD_SECRETS = "syncubus.vault.v1:secrets"
    private const val AAD_TASKS = "syncubus.vault.v1:tasks"
    private const val AAD_PREFS = "syncubus.vault.v1:prefs"
    private const val AAD_RCLONE_CONF = "syncubus.vault.v1:rclone.conf"

    private const val VERIFY_MAGIC = "SYNCUBUS_VAULT_OK_V1"

    const val PREF_AUTOLOCK_TIMEOUT_MS = "pref_vault_autolock_timeout_ms"
    const val PREF_FLAG_SECURE = "pref_vault_flag_secure"
    const val PREF_BIOMETRIC_UNLOCK = BiometricVaultHelper.PREF_BIOMETRIC_UNLOCK
    const val DEFAULT_AUTOLOCK_TIMEOUT_MS = 5 * 60 * 1000L // 5 minutes

    enum class UnlockResult {
        SUCCESS,
        WRONG_PASSWORD,
        BACKOFF,
        BUSY,
        OUT_OF_MEMORY,
        ERROR
    }

    enum class VaultOperationResult {
        SUCCESS,
        WRONG_PASSWORD,
        BACKOFF,
        BUSY,
        OUT_OF_MEMORY,
        SYNC_FAILED,
        ERROR
    }

    enum class BiometricUnlockResult {
        SUCCESS,
        BACKOFF,
        INVALIDATED,
        ERROR
    }

    private const val MAX_BACKOFF_MS = 5 * 60 * 1000L // 5 min ceiling
    private const val MAX_EXTERNAL_FLOW_GRACE_MS = 5 * 60 * 1000L

    @Volatile
    private var masterKey: ByteArray? = null

    @Volatile
    private var isLocking: Boolean = false

    @Volatile
    private var pendingLock: Boolean = false

    @Volatile
    private var lastLockSyncFailed: Boolean = false

    private val sessionGeneration = java.util.concurrent.atomic.AtomicLong(0L)

    private val kdfInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    @Volatile
    private var cachedVaultEnabled: Boolean? = null

    @Volatile
    private var failedAttempts: Int = 0

    @Volatile
    private var nextAllowedAttemptAtMs: Long = 0L

    @Volatile
    private var nextAllowedAttemptElapsedMs: Long = 0L

    @Volatile
    private var backoffBootCount: Int = -1

    @Volatile
    private var backoffLoaded: Boolean = false

    private fun currentBootCount(context: Context): Int {
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
            try {
                android.provider.Settings.Global.getInt(
                    context.applicationContext.contentResolver,
                    android.provider.Settings.Global.BOOT_COUNT
                )
            } catch (_: Exception) {
                -1
            }
        } else {
            -1
        }
    }

    private fun clampBackoffDeadline() {
        val nowWall = System.currentTimeMillis()
        if (nextAllowedAttemptAtMs - nowWall > MAX_BACKOFF_MS) {
            nextAllowedAttemptAtMs = nowWall + MAX_BACKOFF_MS
        }
        val nowElapsed = android.os.SystemClock.elapsedRealtime()
        if (nextAllowedAttemptElapsedMs - nowElapsed > MAX_BACKOFF_MS) {
            nextAllowedAttemptElapsedMs = nowElapsed + MAX_BACKOFF_MS
        }
    }

    private fun isBackoffActive(context: Context): Boolean {
        return remainingBackoffMs(context) > 0L
    }

    private fun remainingBackoffMs(context: Context?): Long {
        val nowWall = System.currentTimeMillis()
        val nowElapsed = android.os.SystemClock.elapsedRealtime()
        val currentBoot = if (context != null) currentBootCount(context) else -1
        val sameBoot = if (context != null) {
            currentBoot >= 0 && backoffBootCount == currentBoot
        } else {
            backoffBootCount >= 0
        }
        if (context != null && currentBoot >= 0 && backoffBootCount != currentBoot && nextAllowedAttemptElapsedMs != 0L) {
            // Device rebooted since backoff was recorded; discard stale monotonic deadline
            // instead of clamping it forward by MAX_BACKOFF_MS.
            nextAllowedAttemptElapsedMs = 0L
            backoffBootCount = -1
        }
        clampBackoffDeadline()
        val wallRem = (nextAllowedAttemptAtMs - nowWall).coerceAtLeast(0L)
        val elapsedRem = if (sameBoot) {
            (nextAllowedAttemptElapsedMs - nowElapsed).coerceAtLeast(0L)
        } else {
            0L
        }
        // Using max of monotonic elapsedRealtime (when same boot) and wall clock prevents
        // bypassing backoff by advancing the wall clock forward in Android Settings.
        return maxOf(wallRem, elapsedRem)
    }

    private fun ensureBackoffLoaded(context: Context) {
        if (backoffLoaded) {
            clampBackoffDeadline()
            return
        }
        val prefs = context.applicationContext.getSharedPreferences(BACKOFF_PREFS_NAME, Context.MODE_PRIVATE)
        failedAttempts = prefs.getInt(KEY_FAILED_ATTEMPTS, 0)
        nextAllowedAttemptAtMs = prefs.getLong(KEY_NEXT_ATTEMPT_MS, 0L)
        nextAllowedAttemptElapsedMs = prefs.getLong(KEY_NEXT_ATTEMPT_ELAPSED_MS, 0L)
        backoffBootCount = prefs.getInt(KEY_BACKOFF_BOOT_COUNT, -1)
        lastLockSyncFailed = prefs.getBoolean(KEY_LOCK_SYNC_FAILED, false)
        backoffLoaded = true
    }

    private fun setLastLockSyncFailed(context: Context, failed: Boolean) {
        lastLockSyncFailed = failed
        context.applicationContext.getSharedPreferences(BACKOFF_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_LOCK_SYNC_FAILED, failed)
            .commit()
        if (!failed) {
            try {
                androidx.core.app.NotificationManagerCompat.from(context.applicationContext).cancel(LOCK_SYNC_NOTIFICATION_ID)
            } catch (_: Exception) {
            }
        }
    }

    private val activeWorkerProcesses = java.util.Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<Process, Boolean>()
    )

    @JvmStatic
    fun registerWorkerProcess(process: Process) {
        activeWorkerProcesses.add(process)
    }

    @JvmStatic
    fun unregisterWorkerProcess(process: Process) {
        activeWorkerProcesses.remove(process)
    }

    private fun terminateActiveWorkerProcesses() {
        val snapshot = ArrayList(activeWorkerProcesses)
        activeWorkerProcesses.clear()
        for (proc in snapshot) {
            try {
                proc.destroy()
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    if (!proc.waitFor(500L, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                        proc.destroyForcibly()
                    }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (_: Exception) {
            }
        }
    }

    private fun persistBackoff(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(BACKOFF_PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putInt(KEY_FAILED_ATTEMPTS, failedAttempts)
            .putLong(KEY_NEXT_ATTEMPT_MS, nextAllowedAttemptAtMs)
            .putLong(KEY_NEXT_ATTEMPT_ELAPSED_MS, nextAllowedAttemptElapsedMs)
            .putInt(KEY_BACKOFF_BOOT_COUNT, backoffBootCount)
            .commit()
    }

    private fun resetBackoff(context: Context) {
        failedAttempts = 0
        nextAllowedAttemptAtMs = 0L
        nextAllowedAttemptElapsedMs = 0L
        backoffBootCount = -1
        backoffLoaded = true
        persistBackoff(context)
    }

    private fun recordFailedAttempt(context: Context) {
        ensureBackoffLoaded(context)
        failedAttempts++
        val shift = (failedAttempts - 1).coerceAtMost(9)
        val backoffMs = minOf(MAX_BACKOFF_MS, 1000L shl shift)
        nextAllowedAttemptAtMs = System.currentTimeMillis() + backoffMs
        nextAllowedAttemptElapsedMs = android.os.SystemClock.elapsedRealtime() + backoffMs
        backoffBootCount = currentBootCount(context)
        persistBackoff(context)
    }

    private val externalFlowTokenSeq = java.util.concurrent.atomic.AtomicLong(0L)
    private val activeExternalFlows = java.util.concurrent.ConcurrentHashMap<Long, Long>()

    @JvmStatic
    fun currentSessionGeneration(): Long = sessionGeneration.get()

    @JvmStatic
    fun didLastLockSyncFail(): Boolean = lastLockSyncFailed

    /**
     * Registers an active external flow (OAuth Custom Tab, biometric prompt, document picker)
     * and returns a token that must be passed to [endExternalFlow]. Each flow expires after
     * 5 minutes so a leaked token can never permanently disable auto-lock.
     */
    @JvmStatic
    fun beginExternalFlow(): Long {
        pruneExpiredExternalFlows()
        val token = externalFlowTokenSeq.incrementAndGet()
        activeExternalFlows[token] = android.os.SystemClock.elapsedRealtime() + MAX_EXTERNAL_FLOW_GRACE_MS
        return token
    }

    @JvmStatic
    fun endExternalFlow(token: Long) {
        if (token > 0L) {
            activeExternalFlows.remove(token)
        }
        pruneExpiredExternalFlows()
    }

    @JvmStatic
    fun clearExternalFlows() {
        activeExternalFlows.clear()
    }

    @JvmStatic
    fun getExternalFlowDeadlineMs(): Long {
        pruneExpiredExternalFlows()
        var maxDeadline = 0L
        for (deadline in activeExternalFlows.values) {
            if (deadline > maxDeadline) {
                maxDeadline = deadline
            }
        }
        return maxDeadline
    }

    private fun pruneExpiredExternalFlows() {
        val now = android.os.SystemClock.elapsedRealtime()
        val it = activeExternalFlows.entries.iterator()
        while (it.hasNext()) {
            if (now >= it.next().value) {
                it.remove()
            }
        }
    }

    @JvmStatic
    val isExternalFlowActive: Boolean
        get() = getExternalFlowDeadlineMs() > 0L

    private const val TAG = "VaultManager"

    private fun vaultDir(context: Context): File = File(context.applicationContext.filesDir, VAULT_DIR_NAME)
    private fun metaFile(context: Context): File = File(vaultDir(context), META_FILE)
    private fun secretsFile(context: Context): File = File(vaultDir(context), SECRETS_FILE)
    private fun tasksFile(context: Context): File = File(vaultDir(context), TASKS_FILE)
    private fun prefsFile(context: Context): File = File(vaultDir(context), PREFS_FILE)
    private fun rcloneConfEncFile(context: Context): File = File(vaultDir(context), RCLONE_CONF_ENC_FILE)
    private fun rcloneConfFile(context: Context): File = File(context.applicationContext.filesDir, RCLONE_CONF_FILE)
    private fun rekeyJournalFile(context: Context): File = File(vaultDir(context), REKEY_JOURNAL_FILE)
    private fun vfsCacheDir(context: Context): File = File(context.applicationContext.cacheDir, "rclone_vfs")

    private fun wipeDirectorySecurely(dir: File) {
        if (!dir.exists()) return
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                wipeDirectorySecurely(child)
            } else {
                VaultCrypto.secureDelete(child)
            }
        }
        dir.delete()
    }

    private fun wipeCacheDirectoryFast(dir: File, deleteRoot: Boolean = true) {
        if (!dir.exists()) return
        val baseCanonical = try {
            dir.canonicalPath + File.separator
        } catch (_: Exception) {
            return
        }
        dir.listFiles()?.forEach { child ->
            val childCanonical = try {
                child.canonicalPath
            } catch (_: Exception) {
                return@forEach
            }
            if (!childCanonical.startsWith(baseCanonical)) {
                // Skip symlinks pointing outside the cache root.
                child.delete()
                return@forEach
            }
            if (child.isDirectory) {
                wipeCacheDirectoryFast(child, deleteRoot = true)
            } else {
                child.delete()
            }
        }
        if (deleteRoot) {
            dir.delete()
        }
    }

    private fun readBoundedBytes(file: File, maxBytes: Int = MAX_ENVELOPE_BYTES): ByteArray {
        val len = file.length()
        if (len > maxBytes.toLong()) {
            throw SecurityException("Vault file exceeds maximum allowed size: ${file.name}")
        }
        return file.readBytes()
    }

    private fun wipePlaintextCaches(appCtx: Context) {
        // Wipe all internal cache contents (Glide image_manager_disk_cache, viewer, share_staging,
        // rclone_vfs, rclone chunks/temp, cache-backend) while preserving pending verified APK updates.
        val cacheRoot = appCtx.cacheDir
        if (cacheRoot.exists()) {
            cacheRoot.listFiles()?.forEach { child ->
                if (child.name == "updates") return@forEach
                if (child.isDirectory) {
                    wipeCacheDirectoryFast(child, deleteRoot = true)
                } else {
                    child.delete()
                }
            }
        }
        androidx.core.content.ContextCompat.getExternalCacheDirs(appCtx).forEach { dir ->
            if (dir != null) {
                wipeCacheDirectoryFast(dir, deleteRoot = false)
            }
        }
        try {
            val glide = com.bumptech.glide.Glide.get(appCtx)
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                glide.clearMemory()
            } else {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    try { glide.clearMemory() } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun wipePlaintextLogsAndCrashFiles(appCtx: Context) {
        ca.pkay.rcloneexplorer.Log2File.wipeLogsSync(appCtx)
        ca.pkay.rcloneexplorer.util.SyncLog.wipeLogsSync(appCtx)
        VaultCrypto.secureDelete(File(appCtx.filesDir, "last_crash.txt"))
        try {
            ca.pkay.rcloneexplorer.notifications.ReportNotifications.clearAll(appCtx)
        } catch (_: Exception) {
        }
    }

    @JvmStatic
    fun isVaultEnabled(context: Context): Boolean {
        cachedVaultEnabled?.let { return it }
        val enabled = metaFile(context).exists() && secretsFile(context).exists()
        cachedVaultEnabled = enabled
        return enabled
    }

    @JvmStatic
    fun isUnlocked(): Boolean = masterKey != null && !isLocking

    @JvmStatic
    fun markPendingLock() {
        pendingLock = true
    }

    @JvmStatic
    @Synchronized
    fun clearPendingLock() {
        if (!isLocking && masterKey != null) {
            pendingLock = false
        }
    }

    @JvmStatic
    fun isLocked(context: Context): Boolean = isVaultEnabled(context) && (pendingLock || !isUnlocked())

    @JvmStatic
    fun getRemainingBackoffSeconds(context: Context): Int {
        val appCtx = context.applicationContext
        ensureBackoffLoaded(appCtx)
        val diff = remainingBackoffMs(appCtx)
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
        return if (prefs.contains(PREF_FLAG_SECURE)) {
            prefs.getBoolean(PREF_FLAG_SECURE, true)
        } else {
            isVaultEnabled(context)
        }
    }

    /**
     * Deletes any leftover plaintext rclone.conf if the app was killed/crashed while unlocked.
     * Safe to call on Application.onCreate().
     */
    @JvmStatic
    @Synchronized
    fun wipeOrphanedPlaintextIfLocked(context: Context) {
        val appCtx = context.applicationContext
        ensureBackoffLoaded(appCtx)
        if (isVaultEnabled(appCtx) && !isUnlocked()) {
            // Preserve unsynced plaintext if the previous lock explicitly retained it after a sync error.
            if (lastLockSyncFailed) {
                FLog.w(TAG, "wipeOrphanedPlaintextIfLocked: preserving retained plaintext from previous failed lock sync")
                notifyLockSyncFailure(appCtx)
                return
            }
            val plainConf = rcloneConfFile(appCtx)
            if (plainConf.exists()) {
                FLog.w(TAG, "wipeOrphanedPlaintextIfLocked: orphaned plaintext rclone.conf found (previous process ended while unlocked)")
                VaultCrypto.secureDelete(plainConf)
            }
            wipeLeftoverConfTempFiles(appCtx)
            wipePlaintextCaches(appCtx)
            wipePlaintextLogsAndCrashFiles(appCtx)
            io.github.x0b.safdav.SafAccessProvider.clearLegacyPersistedAuth(appCtx)
            ca.pkay.rcloneexplorer.Rclone.invalidateConfigCache()
            ca.pkay.rcloneexplorer.VirtualContentProvider.clearInMemoryState()
            // Also wipe plaintext SQLite rows if encrypted vault_tasks.enc exists and DB/WAL isn't already empty
            if (tasksFile(appCtx).exists()) {
                val db = DatabaseHandler.getInstance(appCtx)
                try {
                    if (db.hasPlaintextOrWalData(appCtx)) {
                        db.deleteEveryting()
                        db.purgePlaintextFromDisk()
                    }
                } catch (_: Exception) {
                }
            }
            clearSensitivePrefs(appCtx)
            val dir = vaultDir(appCtx)
            val journal = rekeyJournalFile(appCtx)
            var allRestored = true
            if (journal.exists()) {
                // App crashed mid-rekey swap: roll back all targets from their *.old backups.
                FLog.w(TAG, "wipeOrphanedPlaintextIfLocked: recovering interrupted vault rekey from backups")
                dir.listFiles { f -> f.name.endsWith(".old") }?.forEach { backup ->
                    val targetName = backup.name.removeSuffix(".old")
                    val target = File(dir, targetName)
                    try {
                        VaultCrypto.writeAtomic(target, backup.readBytes())
                    } catch (e: Exception) {
                        allRestored = false
                        FLog.e(TAG, "Failed restoring backup %s", e, backup.name)
                    }
                }
                if (allRestored) {
                    VaultCrypto.secureDelete(journal)
                }
            }
            // Remove leftover staged rekey files; only delete *.old backups if rollback succeeded completely.
            dir.listFiles { f -> f.name.endsWith(".rekey") || (allRestored && f.name.endsWith(".old")) }?.forEach {
                VaultCrypto.secureDelete(it)
            }
        }
    }

    private fun wipeLeftoverConfTempFiles(appCtx: Context) {
        val filesDir = appCtx.filesDir
        filesDir.listFiles()?.forEach { file ->
            val name = file.name
            if (file.isFile && (
                    (name.startsWith(RCLONE_CONF_FILE) && (name.endsWith(".tmp") || name.endsWith(".bak"))) ||
                        name == "rclone.conf.import.bak" ||
                        name == "rcx.json-tmp" ||
                        name == "rcx.prefs-tmp"
                    )
            ) {
                VaultCrypto.secureDelete(file)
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

            // Clear any stale biometric enrollment BEFORE activating metadata/session
            BiometricVaultHelper.clearBiometricData(appCtx)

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

            // 6. Activate unlocked session only after all throwing steps complete
            try {
                resetBackoff(appCtx)
            } catch (_: Exception) {
            }
            VaultCrypto.zero(masterKey)
            masterKey = key
            cachedVaultEnabled = true
            pendingLock = false
            isLocking = false
            setLastLockSyncFailed(appCtx, false)
            sessionGeneration.incrementAndGet()
        } catch (t: Throwable) {
            VaultCrypto.zero(key)
            // Roll back partial vault directory if metadata wasn't written yet
            if (!metaFile(appCtx).exists()) {
                dir.listFiles()?.forEach { VaultCrypto.secureDelete(it) }
                dir.delete()
                cachedVaultEnabled = false
            }
            throw t
        }
    }

    /**
     * Attempts to unlock the vault with [password].
     * Returns true on success; false on wrong password, backoff window, OOM, or tampered vault.
     */
    @JvmStatic
    fun unlock(context: Context, password: CharArray): Boolean {
        return unlockWithResult(context, password) == UnlockResult.SUCCESS
    }

    /**
     * Attempts to unlock the vault with [password] and returns a typed [UnlockResult].
     * Runs Argon2id key derivation outside the global monitor so status checks and UI
     * threads are never stalled by KDF work.
     */
    @JvmStatic
    fun unlockWithResult(context: Context, password: CharArray): UnlockResult {
        val appCtx = context.applicationContext
        val meta = synchronized(this) {
            if (!isVaultEnabled(appCtx) || (masterKey != null && !isLocking && !pendingLock)) {
                return UnlockResult.SUCCESS
            }
            ensureBackoffLoaded(appCtx)
            if (isBackoffActive(appCtx)) {
                return UnlockResult.BACKOFF
            }
            readMeta(appCtx) ?: return UnlockResult.ERROR
        }

        if (!kdfInFlight.compareAndSet(false, true)) {
            return UnlockResult.BUSY
        }
        var candidateKey: ByteArray? = try {
            VaultCrypto.deriveKey(password, meta.first, meta.second)
        } catch (_: OutOfMemoryError) {
            return UnlockResult.OUT_OF_MEMORY
        } catch (e: Exception) {
            FLog.e(TAG, "unlockWithResult: key derivation failed", e)
            return UnlockResult.ERROR
        } finally {
            kdfInFlight.set(false)
        }

        return synchronized(this) {
            try {
                if (!isVaultEnabled(appCtx) || (masterKey != null && !isLocking && !pendingLock)) {
                    return@synchronized UnlockResult.SUCCESS
                }
                val latestMeta = readMeta(appCtx) ?: return@synchronized UnlockResult.ERROR
                if (!latestMeta.first.contentEquals(meta.first)) {
                    // Vault salt rotated while deriving; ask user to retry without penalizing.
                    return@synchronized UnlockResult.BUSY
                }
                ensureBackoffLoaded(appCtx)
                if (isBackoffActive(appCtx)) {
                    return@synchronized UnlockResult.BACKOFF
                }
                val key = candidateKey ?: return@synchronized UnlockResult.ERROR
                decryptAndRestoreWithKey(appCtx, key)
                VaultCrypto.zero(masterKey)
                masterKey = key
                candidateKey = null
                pendingLock = false
                isLocking = false
                setLastLockSyncFailed(appCtx, false)
                sessionGeneration.incrementAndGet()
                ca.pkay.rcloneexplorer.Rclone.invalidateConfigCache()
                resetBackoff(appCtx)
                restoreAppShortcutsAsync(appCtx)
                UnlockResult.SUCCESS
            } catch (_: OutOfMemoryError) {
                UnlockResult.OUT_OF_MEMORY
            } catch (_: javax.crypto.AEADBadTagException) {
                recordFailedAttempt(appCtx)
                UnlockResult.WRONG_PASSWORD
            } catch (_: SecurityException) {
                recordFailedAttempt(appCtx)
                UnlockResult.WRONG_PASSWORD
            } catch (e: Exception) {
                FLog.e(TAG, "unlockWithResult failed", e)
                recordFailedAttempt(appCtx)
                UnlockResult.ERROR
            } finally {
                VaultCrypto.zero(candidateKey)
            }
        }
    }

    /**
     * Returns true when biometric unlock is enabled, enrolled, and currently usable on this device.
     */
    @JvmStatic
    fun isBiometricUnlockActive(context: Context): Boolean {
        val appCtx = context.applicationContext
        return isVaultEnabled(appCtx) && BiometricVaultHelper.isUsable(appCtx)
    }

    /**
     * Encrypts the active in-memory master key with the biometric-authenticated [cipher].
     * Requires the vault to be currently unlocked.
     */
    @JvmStatic
    @Synchronized
    fun enableBiometricUnlock(context: Context, cipher: javax.crypto.Cipher): Boolean {
        val appCtx = context.applicationContext
        val key = masterKey ?: return false
        if (!isVaultEnabled(appCtx)) {
            return false
        }
        val saltHex = readMetaSaltHex(appCtx) ?: return false
        return BiometricVaultHelper.sealAndSave(appCtx, cipher, key, saltHex)
    }

    /**
     * Disables biometric unlock and securely removes the wrapped key blob and Keystore entry.
     */
    @JvmStatic
    @Synchronized
    fun disableBiometricUnlock(context: Context) {
        BiometricVaultHelper.clearBiometricData(context.applicationContext)
    }

    /**
     * Attempts to unlock the vault using a biometric-authenticated decrypt [cipher].
     * Never persists the master password; decrypts and verifies all vault envelopes in memory
     * before writing any plaintext to disk.
     */
    @JvmStatic
    @Synchronized
    fun unlockWithBiometric(context: Context, cipher: javax.crypto.Cipher): BiometricUnlockResult {
        val appCtx = context.applicationContext
        if (!isVaultEnabled(appCtx) || (masterKey != null && !isLocking && !pendingLock)) {
            return BiometricUnlockResult.SUCCESS
        }
        ensureBackoffLoaded(appCtx)
        if (isBackoffActive(appCtx)) {
            return BiometricUnlockResult.BACKOFF
        }
        val saltHex = readMetaSaltHex(appCtx) ?: return BiometricUnlockResult.INVALIDATED
        var candidateKey: ByteArray? = null
        return try {
            candidateKey = BiometricVaultHelper.unseal(appCtx, cipher, saltHex)
                ?: return BiometricUnlockResult.INVALIDATED
            decryptAndRestoreWithKey(appCtx, candidateKey)
            VaultCrypto.zero(masterKey)
            masterKey = candidateKey
            candidateKey = null
            pendingLock = false
            isLocking = false
            setLastLockSyncFailed(appCtx, false)
            sessionGeneration.incrementAndGet()
            ca.pkay.rcloneexplorer.Rclone.invalidateConfigCache()
            resetBackoff(appCtx)
            restoreAppShortcutsAsync(appCtx)
            BiometricUnlockResult.SUCCESS
        } catch (_: OutOfMemoryError) {
            BiometricUnlockResult.ERROR
        } catch (e: javax.crypto.AEADBadTagException) {
            FLog.w(TAG, "unlockWithBiometric: authentication tag mismatch; clearing enrollment", e)
            BiometricVaultHelper.clearBiometricData(appCtx)
            BiometricUnlockResult.INVALIDATED
        } catch (e: javax.crypto.BadPaddingException) {
            FLog.w(TAG, "unlockWithBiometric: bad padding; clearing enrollment", e)
            BiometricVaultHelper.clearBiometricData(appCtx)
            BiometricUnlockResult.INVALIDATED
        } catch (e: javax.crypto.IllegalBlockSizeException) {
            FLog.w(TAG, "unlockWithBiometric: invalid block size; clearing enrollment", e)
            BiometricVaultHelper.clearBiometricData(appCtx)
            BiometricUnlockResult.INVALIDATED
        } catch (e: IllegalArgumentException) {
            FLog.w(TAG, "unlockWithBiometric: corrupted envelope; clearing enrollment", e)
            BiometricVaultHelper.clearBiometricData(appCtx)
            BiometricUnlockResult.INVALIDATED
        } catch (e: SecurityException) {
            FLog.w(TAG, "unlockWithBiometric: security validation failed; clearing enrollment", e)
            BiometricVaultHelper.clearBiometricData(appCtx)
            BiometricUnlockResult.INVALIDATED
        } catch (e: Exception) {
            FLog.e(TAG, "unlockWithBiometric: failed to unlock vault", e)
            BiometricUnlockResult.ERROR
        } finally {
            VaultCrypto.zero(candidateKey)
        }
    }

    private fun decryptAndRestoreWithKey(appCtx: Context, candidateKey: ByteArray) {
        var secretsPlain: ByteArray? = null
        var confBytes: ByteArray? = null
        var tasksBytes: ByteArray? = null
        var prefsBytes: ByteArray? = null
        var wrotePlaintext = false
        try {
            // Decrypt and validate ALL envelopes in memory before writing any plaintext to disk.
            secretsPlain = VaultCrypto.decrypt(readBoundedBytes(secretsFile(appCtx)), candidateKey, AAD_SECRETS)
            val secretsJson = JSONObject(String(secretsPlain, StandardCharsets.UTF_8))
            if (secretsJson.optString("magic") != VERIFY_MAGIC) {
                throw SecurityException("Vault verification marker mismatch")
            }

            val confEncFile = rcloneConfEncFile(appCtx)
            if (confEncFile.exists()) {
                confBytes = VaultCrypto.decrypt(readBoundedBytes(confEncFile), candidateKey, AAD_RCLONE_CONF)
            }
            val tFile = tasksFile(appCtx)
            if (tFile.exists()) {
                tasksBytes = VaultCrypto.decrypt(readBoundedBytes(tFile), candidateKey, AAD_TASKS)
            }
            val pFile = prefsFile(appCtx)
            val prefsJson = if (pFile.exists()) {
                prefsBytes = VaultCrypto.decrypt(readBoundedBytes(pFile), candidateKey, AAD_PREFS)
                JSONObject(String(prefsBytes, StandardCharsets.UTF_8))
            } else {
                null
            }

            wrotePlaintext = true
            if (confBytes != null) {
                VaultCrypto.writeAtomic(rcloneConfFile(appCtx), confBytes)
            }
            if (tasksBytes != null) {
                Importer.importJson(String(tasksBytes, StandardCharsets.UTF_8), appCtx)
            }
            if (prefsJson != null) {
                restoreSensitivePrefs(appCtx, prefsJson)
            }
        } catch (t: Throwable) {
            if (wrotePlaintext) {
                wipeRestoredPlaintext(appCtx)
            }
            throw t
        } finally {
            VaultCrypto.zero(secretsPlain)
            VaultCrypto.zero(confBytes)
            VaultCrypto.zero(tasksBytes)
            VaultCrypto.zero(prefsBytes)
        }
    }

    private fun wipeRestoredPlaintext(appCtx: Context) {
        VaultCrypto.secureDelete(rcloneConfFile(appCtx))
        ca.pkay.rcloneexplorer.Rclone.invalidateConfigCache()
        val db = DatabaseHandler.getInstance(appCtx)
        try {
            db.deleteEveryting()
            db.purgePlaintextFromDisk()
        } catch (_: Exception) {
        }
        clearSensitivePrefs(appCtx)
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
        }
        // Do NOT delete rclone.conf.enc when plainConf is absent to avoid accidental backup loss.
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
     * Atomically runs [action] under the vault lock monitor if and only if the vault is
     * currently unlocked (or disabled). Prevents lock-vs-import/OAuth races from writing
     * plaintext `rclone.conf` after lock completes.
     */
    @JvmStatic
    @Synchronized
    fun runIfUnlocked(context: Context, action: () -> Boolean): Boolean {
        val appCtx = context.applicationContext
        if (isLocked(appCtx)) {
            return false
        }
        return action()
    }

    /**
     * Locks the vault: saves any updated plaintext data back into encrypted envelopes,
     * securely wipes plaintext copies on disk, stops local servers/searches, and zeroes
     * the in-memory master key. Returns true if encrypted sync succeeded cleanly.
     */
    @JvmStatic
    @JvmOverloads
    @Synchronized
    fun lock(context: Context, reason: String = "manual"): Boolean {
        val appCtx = context.applicationContext
        if (!isVaultEnabled(appCtx)) {
            return true
        }
        FLog.w(TAG, "Vault locked (reason=%s)", reason)
        isLocking = true
        clearExternalFlows()
        sessionGeneration.incrementAndGet()

        var syncSucceeded = true
        try {
            // Stop services, local WebDAV/RCD/search processes, and workers that hold live access.
            try {
                RcdService.stopActiveProcess()
                StreamingService.stopActiveProcess()
                ThumbnailsLoadingService.stopActiveProcess()
                ca.pkay.rcloneexplorer.search.RemoteSearchEngine.cancelAll()
                io.github.x0b.safdav.SafAccessProvider.stopServer()
                io.github.x0b.safdav.SafAccessProvider.clearLegacyPersistedAuth(appCtx)
                ca.pkay.rcloneexplorer.VirtualContentProvider.clearInMemoryState()
                appCtx.stopService(Intent(appCtx, RcdService::class.java))
                appCtx.stopService(Intent(appCtx, StreamingService::class.java))
                appCtx.stopService(Intent(appCtx, ThumbnailsLoadingService::class.java))
                appCtx.stopService(Intent(appCtx, SyncService::class.java))
                ca.pkay.rcloneexplorer.workmanager.SyncManager(appCtx).cancel()
                ca.pkay.rcloneexplorer.workmanager.EphemeralTaskManager(appCtx).cancel()
                terminateActiveWorkerProcesses()
                androidx.work.WorkManager.getInstance(appCtx).pruneWork()
            } catch (_: Exception) {
            }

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
            // Always wipe cached streamed/downloaded plaintext files, thumbnails, logs, and crash files on lock.
            wipePlaintextCaches(appCtx)
            wipePlaintextLogsAndCrashFiles(appCtx)
            if (syncSucceeded) {
                VaultCrypto.secureDelete(rcloneConfFile(appCtx))
                wipeLeftoverConfTempFiles(appCtx)
                val db = DatabaseHandler.getInstance(appCtx)
                try {
                    db.deleteEveryting()
                    if (!db.purgePlaintextFromDisk()) {
                        FLog.w(TAG, "lock: DB WAL checkpoint did not complete cleanly")
                    }
                } catch (e: Exception) {
                    FLog.e(TAG, "lock: DB purge error", e)
                }
                clearSensitivePrefs(appCtx)
                try {
                    ca.pkay.rcloneexplorer.AppShortcutsHelper.removeAllAppShortcuts(appCtx)
                } catch (_: Exception) {
                }
                setLastLockSyncFailed(appCtx, false)
            } else {
                setLastLockSyncFailed(appCtx, true)
                FLog.e(TAG, "lock: plaintext retained on disk because encrypted vault sync failed")
                notifyLockSyncFailure(appCtx)
            }
            VaultCrypto.zero(masterKey)
            masterKey = null
            ca.pkay.rcloneexplorer.Rclone.invalidateConfigCache()
            ca.pkay.rcloneexplorer.SyncubusApplication.enforceSecureFlagOnLiveActivities()
            return syncSucceeded
        } finally {
            pendingLock = false
            isLocking = false
        }
    }

    /**
     * Changes the vault password by generating a brand-new 64-byte salt and re-encrypting all envelopes.
     * Stages every new envelope to `*.rekey` files before swapping them into place so a mid-write
     * failure or crash cannot leave the vault partially encrypted with two different keys.
     */
    @JvmStatic
    fun changePassword(context: Context, currentPassword: CharArray, newPassword: CharArray): Boolean =
        changePasswordWithResult(context, currentPassword, newPassword) == VaultOperationResult.SUCCESS

    /**
     * Changes the vault password without holding the global monitor during Argon2id derivations.
     */
    @JvmStatic
    fun changePasswordWithResult(
        context: Context,
        currentPassword: CharArray,
        newPassword: CharArray
    ): VaultOperationResult {
        val appCtx = context.applicationContext
        require(newPassword.size >= 8) { "New password must be at least 8 characters" }
        val verifyRes = verifyPasswordWithResult(appCtx, currentPassword)
        if (verifyRes != VaultOperationResult.SUCCESS) {
            return verifyRes
        }
        val metaSnapshot = synchronized(this) {
            if (!isVaultEnabled(appCtx) || masterKey == null) return VaultOperationResult.ERROR
            readMeta(appCtx) ?: return VaultOperationResult.ERROR
        }
        if (!kdfInFlight.compareAndSet(false, true)) {
            return VaultOperationResult.BUSY
        }
        val newSalt = VaultCrypto.generateSalt(VaultCrypto.SALT_LENGTH_BYTES)
        val params = VaultCrypto.KdfParams()
        val newKey = try {
            VaultCrypto.deriveKey(newPassword, newSalt, params)
        } catch (_: OutOfMemoryError) {
            return VaultOperationResult.OUT_OF_MEMORY
        } catch (e: Exception) {
            FLog.e(TAG, "changePassword: key derivation failed", e)
            return VaultOperationResult.ERROR
        } finally {
            kdfInFlight.set(false)
        }
        return synchronized(this) {
            val oldKey = masterKey ?: run {
                VaultCrypto.zero(newKey)
                return@synchronized VaultOperationResult.ERROR
            }
            val latestMeta = readMeta(appCtx) ?: run {
                VaultCrypto.zero(newKey)
                return@synchronized VaultOperationResult.ERROR
            }
            if (!latestMeta.first.contentEquals(metaSnapshot.first)) {
                VaultCrypto.zero(newKey)
                return@synchronized VaultOperationResult.BUSY
            }
            // Ensure latest plaintext state is persisted into envelopes first
            try {
                syncRcloneConfToVault(appCtx)
                if (!syncTasksToVault(appCtx)) {
                    VaultCrypto.zero(newKey)
                    return@synchronized VaultOperationResult.SYNC_FAILED
                }
                syncPrefsToVault(appCtx)
            } catch (e: Exception) {
                FLog.e(TAG, "changePassword: pre-rekey sync failed", e)
                VaultCrypto.zero(newKey)
                return@synchronized VaultOperationResult.SYNC_FAILED
            }

            val stagedPairs = mutableListOf<Pair<File, File>>()
            try {
                val dir = vaultDir(appCtx)
                val secretsPlain = VaultCrypto.decrypt(readBoundedBytes(secretsFile(appCtx)), oldKey, AAD_SECRETS)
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

                // All new envelopes are encrypted and fsynced on disk; back up old files and write
                // a rollback journal before swapping so any crash mid-swap recovers cleanly on next launch.
                val swapped = mutableListOf<Pair<File, File>>()
                val journal = rekeyJournalFile(appCtx)
                try {
                    for ((_, target) in stagedPairs) {
                        val backup = File(dir, "${target.name}.old")
                        if (target.exists()) {
                            VaultCrypto.writeAtomic(backup, target.readBytes())
                            swapped.add(backup to target)
                        }
                    }
                    VaultCrypto.writeAtomic(journal, "SWAPPING".toByteArray(StandardCharsets.UTF_8))
                    for ((staged, target) in stagedPairs) {
                        VaultCrypto.writeAtomic(target, staged.readBytes())
                    }
                    // Commit point: all targets (including meta.json) now hold the new key; clear journal first.
                    VaultCrypto.secureDelete(journal)
                    for ((staged, _) in stagedPairs) {
                        VaultCrypto.secureDelete(staged)
                    }
                    for ((backup, _) in swapped) {
                        VaultCrypto.secureDelete(backup)
                    }
                } catch (swapErr: Throwable) {
                    var allRestored = true
                    for ((backup, target) in swapped) {
                        if (backup.exists()) {
                            try {
                                VaultCrypto.writeAtomic(target, backup.readBytes())
                                VaultCrypto.secureDelete(backup)
                            } catch (restoreErr: Throwable) {
                                allRestored = false
                                FLog.e(TAG, "changePassword: failed to restore backup %s", restoreErr, backup.name)
                            }
                        }
                    }
                    if (allRestored) {
                        VaultCrypto.secureDelete(journal)
                    }
                    throw swapErr
                }

                // Vault key & salt rotated — invalidate any previously enrolled biometric key blob.
                BiometricVaultHelper.clearBiometricData(appCtx)
                VaultCrypto.zero(masterKey)
                masterKey = newKey
                resetBackoff(appCtx)
                VaultOperationResult.SUCCESS
            } catch (_: OutOfMemoryError) {
                for ((staged, _) in stagedPairs) {
                    if (staged.exists()) VaultCrypto.secureDelete(staged)
                }
                VaultCrypto.zero(newKey)
                VaultOperationResult.OUT_OF_MEMORY
            } catch (e: Exception) {
                FLog.e(TAG, "changePassword failed", e)
                for ((staged, _) in stagedPairs) {
                    if (staged.exists()) VaultCrypto.secureDelete(staged)
                }
                VaultCrypto.zero(newKey)
                VaultOperationResult.ERROR
            }
        }
    }

    /**
     * Disables the password vault after verifying [currentPassword], restoring plaintext storage.
     */
    @JvmStatic
    fun disableVault(context: Context, currentPassword: CharArray): Boolean =
        disableVaultWithResult(context, currentPassword) == VaultOperationResult.SUCCESS

    @JvmStatic
    fun disableVaultWithResult(context: Context, currentPassword: CharArray): VaultOperationResult {
        val appCtx = context.applicationContext
        val verifyRes = verifyPasswordWithResult(appCtx, currentPassword)
        if (verifyRes != VaultOperationResult.SUCCESS) {
            return verifyRes
        }
        return synchronized(this) {
            val key = masterKey ?: return@synchronized VaultOperationResult.ERROR
            try {
                // Ensure current unlocked state is preserved before deleting vault files
                val confEnc = rcloneConfEncFile(appCtx)
                if (confEnc.exists() && !rcloneConfFile(appCtx).exists()) {
                    val confBytes = VaultCrypto.decrypt(readBoundedBytes(confEnc), key, AAD_RCLONE_CONF)
                    try {
                        VaultCrypto.writeAtomic(rcloneConfFile(appCtx), confBytes)
                    } finally {
                        VaultCrypto.zero(confBytes)
                    }
                }
                BiometricVaultHelper.clearBiometricData(appCtx)
                // Delete vault_meta.json FIRST so a partial failure never leaves the vault marked enabled
                // with missing encrypted envelopes.
                val meta = metaFile(appCtx)
                if (meta.exists()) {
                    VaultCrypto.secureDelete(meta)
                }
                vaultDir(appCtx).listFiles()?.forEach { VaultCrypto.secureDelete(it) }
                vaultDir(appCtx).delete()
                val stillEnabled = metaFile(appCtx).exists() && secretsFile(appCtx).exists()
                cachedVaultEnabled = stillEnabled
                if (stillEnabled) {
                    return@synchronized VaultOperationResult.ERROR
                }
                VaultCrypto.zero(masterKey)
                masterKey = null
                pendingLock = false
                isLocking = false
                setLastLockSyncFailed(appCtx, false)
                sessionGeneration.incrementAndGet()
                ca.pkay.rcloneexplorer.Rclone.invalidateConfigCache()
                resetBackoff(appCtx)
                VaultOperationResult.SUCCESS
            } catch (_: OutOfMemoryError) {
                VaultOperationResult.OUT_OF_MEMORY
            } catch (e: Exception) {
                FLog.e(TAG, "disableVault failed", e)
                VaultOperationResult.ERROR
            }
        }
    }

    @JvmStatic
    fun verifyPassword(context: Context, password: CharArray): Boolean =
        verifyPasswordWithResult(context, password) == VaultOperationResult.SUCCESS

    @JvmStatic
    fun verifyPasswordWithResult(context: Context, password: CharArray): VaultOperationResult {
        val appCtx = context.applicationContext
        val meta = synchronized(this) {
            if (!isVaultEnabled(appCtx)) return VaultOperationResult.ERROR
            ensureBackoffLoaded(appCtx)
            if (isBackoffActive(appCtx)) {
                return VaultOperationResult.BACKOFF
            }
            readMeta(appCtx) ?: return VaultOperationResult.ERROR
        }
        if (!kdfInFlight.compareAndSet(false, true)) {
            return VaultOperationResult.BUSY
        }
        val candidate = try {
            VaultCrypto.deriveKey(password, meta.first, meta.second)
        } catch (_: OutOfMemoryError) {
            return VaultOperationResult.OUT_OF_MEMORY
        } catch (e: Exception) {
            FLog.e(TAG, "verifyPassword failed during key derivation", e)
            return VaultOperationResult.ERROR
        } finally {
            kdfInFlight.set(false)
        }
        return synchronized(this) {
            try {
                if (!isVaultEnabled(appCtx)) return@synchronized VaultOperationResult.ERROR
                val latestMeta = readMeta(appCtx) ?: return@synchronized VaultOperationResult.ERROR
                if (!latestMeta.first.contentEquals(meta.first)) {
                    return@synchronized VaultOperationResult.BUSY
                }
                val plain = VaultCrypto.decrypt(readBoundedBytes(secretsFile(appCtx)), candidate, AAD_SECRETS)
                val json = JSONObject(String(plain, StandardCharsets.UTF_8))
                VaultCrypto.zero(plain)
                val ok = json.optString("magic") == VERIFY_MAGIC
                if (ok) {
                    resetBackoff(appCtx)
                    VaultOperationResult.SUCCESS
                } else {
                    recordFailedAttempt(appCtx)
                    VaultOperationResult.WRONG_PASSWORD
                }
            } catch (_: javax.crypto.AEADBadTagException) {
                recordFailedAttempt(appCtx)
                VaultOperationResult.WRONG_PASSWORD
            } catch (_: SecurityException) {
                recordFailedAttempt(appCtx)
                VaultOperationResult.WRONG_PASSWORD
            } catch (_: OutOfMemoryError) {
                VaultOperationResult.OUT_OF_MEMORY
            } catch (e: Exception) {
                FLog.e(TAG, "verifyPassword failed", e)
                VaultOperationResult.ERROR
            } finally {
                VaultCrypto.zero(candidate)
            }
        }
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
            val json = JSONObject(String(readBoundedBytes(metaFile(context), MAX_META_BYTES), StandardCharsets.UTF_8))
            if (json.optInt("version", -1) != VaultCrypto.VAULT_FORMAT_VERSION) {
                FLog.w(TAG, "Unsupported vault metadata version: %d", json.optInt("version", -1))
                return null
            }
            val kdf = json.optString("kdf", "argon2id")
            if (kdf != "argon2id") {
                FLog.w(TAG, "Unsupported vault KDF: %s", kdf)
                return null
            }
            val salt = VaultCrypto.hexToBytes(json.getString("saltHex"))
            if (salt.size != VaultCrypto.SALT_LENGTH_BYTES) {
                FLog.w(TAG, "Unexpected vault salt length: %d", salt.size)
                return null
            }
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

    private fun readMetaSaltHex(context: Context): String? {
        return try {
            val json = JSONObject(String(readBoundedBytes(metaFile(context), MAX_META_BYTES), StandardCharsets.UTF_8))
            val saltHex = json.getString("saltHex").trim()
            saltHex.ifEmpty { null }
        } catch (_: Exception) {
            null
        }
    }

    private fun extractStringSetJson(prefs: android.content.SharedPreferences, key: String): org.json.JSONArray {
        val arr = org.json.JSONArray()
        val raw = prefs.all[key]
        if (raw is Set<*>) {
            raw.forEach { if (it is String) arr.put(it) }
        }
        return arr
    }

    private fun restoreAppShortcutsAsync(appCtx: Context) {
        val gen = sessionGeneration.get()
        Thread({
            try {
                if (isLocked(appCtx) || sessionGeneration.get() != gen) return@Thread
                val prefs = PreferenceManager.getDefaultSharedPreferences(appCtx)
                val savedIds = prefs.getStringSet(appCtx.getString(R.string.shared_preferences_app_shortcuts), emptySet()).orEmpty()
                if (savedIds.isEmpty()) return@Thread
                val remotes = ca.pkay.rcloneexplorer.Rclone(appCtx).getRemotes()
                val matched = remotes.filter {
                    savedIds.contains(ca.pkay.rcloneexplorer.AppShortcutsHelper.getUniqueIdFromString(it.name))
                }.toMutableList()
                if (!isLocked(appCtx) && sessionGeneration.get() == gen && matched.isNotEmpty()) {
                    ca.pkay.rcloneexplorer.AppShortcutsHelper.populateAppShortcuts(appCtx, matched)
                }
            } catch (_: Exception) {
            }
        }, "vault-restore-shortcuts").apply { isDaemon = true }.start()
    }

    private fun restoreStringSet(
        editor: android.content.SharedPreferences.Editor,
        json: JSONObject,
        jsonKey: String,
        prefKey: String
    ) {
        if (!json.has(jsonKey) || json.isNull(jsonKey)) return
        val arr = json.optJSONArray(jsonKey) ?: return
        val set = HashSet<String>(arr.length())
        for (i in 0 until arr.length()) {
            val v = arr.optString(i, "")
            if (v.isNotEmpty()) set.add(v)
        }
        editor.putStringSet(prefKey, set)
    }

    private fun extractSensitivePrefs(context: Context): JSONObject {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val prefixKeyRoot = context.getString(R.string.pref_key_renamed_remote_prefix, "")
        val renamedPrefixes = JSONObject()
        for ((k, v) in prefs.all) {
            if (k.startsWith(prefixKeyRoot) && v is String) {
                renamedPrefixes.put(k, v)
            }
        }
        val accessibleLocations = when (val raw = prefs.all[context.getString(R.string.pref_key_accessible_storage_locations)]) {
            is String -> raw
            is Set<*> -> raw.filterIsInstance<String>().joinToString("|")
            else -> ""
        }
        return JSONObject().apply {
            put("proxyUser", prefs.getString(context.getString(R.string.pref_key_proxy_username), "") ?: "")
            put("proxyPass", prefs.getString(context.getString(R.string.pref_key_proxy_password), "") ?: "")
            put("useProxy", prefs.getBoolean(context.getString(R.string.pref_key_use_proxy), false))
            put("proxyProtocol", prefs.getString(context.getString(R.string.pref_key_proxy_protocol), "http") ?: "http")
            put("proxyHost", prefs.getString(context.getString(R.string.pref_key_proxy_host), "localhost") ?: "localhost")
            put("proxyPort", prefs.getInt(context.getString(R.string.pref_key_proxy_port), 8080))
            put("noProxyHosts", prefs.getString(context.getString(R.string.pref_key_no_proxy_hosts), "localhost,127.0.0.1,::1") ?: "localhost,127.0.0.1,::1")
            put("renamedRemotes", extractStringSetJson(prefs, context.getString(R.string.pref_key_renamed_remotes)))
            put("renamedPrefixes", renamedPrefixes)
            put("pinnedRemotes", extractStringSetJson(prefs, context.getString(R.string.shared_preferences_pinned_remotes)))
            put("drawerPinnedRemotes", extractStringSetJson(prefs, context.getString(R.string.shared_preferences_drawer_pinned_remotes)))
            put("hiddenRemotes", extractStringSetJson(prefs, context.getString(R.string.shared_preferences_hidden_remotes)))
            put("localAliasRemotes", extractStringSetJson(prefs, context.getString(R.string.pref_key_local_alias_remotes)))
            put("accessibleStorageLocations", accessibleLocations)
            put("appShortcuts", extractStringSetJson(prefs, context.getString(R.string.shared_preferences_app_shortcuts)))
        }
    }

    private fun restoreSensitivePrefs(context: Context, json: JSONObject) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val editor = prefs.edit()
            .putString(context.getString(R.string.pref_key_proxy_username), json.optString("proxyUser", ""))
            .putString(context.getString(R.string.pref_key_proxy_password), json.optString("proxyPass", ""))
        // Restore additional keys only when present (preserves compatibility with existing v1 vaults).
        if (json.has("useProxy")) {
            editor.putBoolean(context.getString(R.string.pref_key_use_proxy), json.optBoolean("useProxy", false))
        }
        if (json.has("proxyProtocol")) {
            editor.putString(context.getString(R.string.pref_key_proxy_protocol), json.optString("proxyProtocol", "http"))
        }
        if (json.has("proxyHost")) {
            editor.putString(context.getString(R.string.pref_key_proxy_host), json.optString("proxyHost", "localhost"))
        }
        if (json.has("proxyPort")) {
            editor.putInt(context.getString(R.string.pref_key_proxy_port), json.optInt("proxyPort", 8080))
        }
        if (json.has("noProxyHosts")) {
            editor.putString(context.getString(R.string.pref_key_no_proxy_hosts), json.optString("noProxyHosts", "localhost,127.0.0.1,::1"))
        }
        restoreStringSet(editor, json, "renamedRemotes", context.getString(R.string.pref_key_renamed_remotes))
        json.optJSONObject("renamedPrefixes")?.let { prefixes ->
            val keys = prefixes.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                editor.putString(k, prefixes.optString(k, ""))
            }
        }
        restoreStringSet(editor, json, "pinnedRemotes", context.getString(R.string.shared_preferences_pinned_remotes))
        restoreStringSet(editor, json, "drawerPinnedRemotes", context.getString(R.string.shared_preferences_drawer_pinned_remotes))
        restoreStringSet(editor, json, "hiddenRemotes", context.getString(R.string.shared_preferences_hidden_remotes))
        restoreStringSet(editor, json, "localAliasRemotes", context.getString(R.string.pref_key_local_alias_remotes))
        if (json.has("accessibleStorageLocations") && !json.isNull("accessibleStorageLocations")) {
            val rawLoc = json.opt("accessibleStorageLocations")
            val locStr = when (rawLoc) {
                is String -> rawLoc
                is org.json.JSONArray -> (0 until rawLoc.length())
                    .map { rawLoc.optString(it, "") }
                    .filter { it.isNotEmpty() }
                    .joinToString("|")
                else -> ""
            }
            editor.putString(context.getString(R.string.pref_key_accessible_storage_locations), locStr)
        }
        restoreStringSet(editor, json, "appShortcuts", context.getString(R.string.shared_preferences_app_shortcuts))
        editor.commit()
    }

    private fun clearSensitivePrefs(context: Context) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val prefixKeyRoot = context.getString(R.string.pref_key_renamed_remote_prefix, "")
        val editor = prefs.edit()
            .remove(context.getString(R.string.pref_key_proxy_username))
            .remove(context.getString(R.string.pref_key_proxy_password))
            .remove(context.getString(R.string.pref_key_use_proxy))
            .remove(context.getString(R.string.pref_key_proxy_protocol))
            .remove(context.getString(R.string.pref_key_proxy_host))
            .remove(context.getString(R.string.pref_key_proxy_port))
            .remove(context.getString(R.string.pref_key_no_proxy_hosts))
            .remove(context.getString(R.string.pref_key_renamed_remotes))
            .remove(context.getString(R.string.shared_preferences_pinned_remotes))
            .remove(context.getString(R.string.shared_preferences_drawer_pinned_remotes))
            .remove(context.getString(R.string.shared_preferences_hidden_remotes))
            .remove(context.getString(R.string.pref_key_local_alias_remotes))
            .remove(context.getString(R.string.pref_key_accessible_storage_locations))
            .remove(context.getString(R.string.shared_preferences_app_shortcuts))
        prefs.all.keys.filter { it.startsWith(prefixKeyRoot) }.forEach { editor.remove(it) }
        editor.commit()
    }

    private fun notifyLockSyncFailure(context: Context) {
        try {
            if (!ca.pkay.rcloneexplorer.util.PermissionManager(context).grantedNotifications()) {
                return
            }
            val channelId = "syncubus_vault_alerts"
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                ca.pkay.rcloneexplorer.util.NotificationUtils.createNotificationChannel(
                    context,
                    channelId,
                    context.getString(R.string.security_settings_header),
                    android.app.NotificationManager.IMPORTANCE_HIGH,
                    context.getString(R.string.vault_lock_sync_warning)
                )
            }
            val intent = Intent(context, ca.pkay.rcloneexplorer.Activities.VaultUnlockActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val piFlags = (if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                android.app.PendingIntent.FLAG_IMMUTABLE
            } else 0) or android.app.PendingIntent.FLAG_UPDATE_CURRENT
            val pi = android.app.PendingIntent.getActivity(context, LOCK_SYNC_NOTIFICATION_ID, intent, piFlags)
            val notification = androidx.core.app.NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_stat_syncubus)
                .setContentTitle(context.getString(R.string.vault_unlock_title))
                .setContentText(context.getString(R.string.vault_lock_sync_warning))
                .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
                .setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            ca.pkay.rcloneexplorer.util.NotificationUtils.createNotification(context, LOCK_SYNC_NOTIFICATION_ID, notification)
        } catch (_: Exception) {
        }
    }
}
