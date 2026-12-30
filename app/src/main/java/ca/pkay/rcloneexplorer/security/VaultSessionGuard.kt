package ca.pkay.rcloneexplorer.security

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import ca.pkay.rcloneexplorer.util.FLog
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Automatically locks the password vault after the configured background timeout.
 */
class VaultSessionGuard(private val context: Context) : DefaultLifecycleObserver {

    companion object {
        private const val TAG = "VaultSessionGuard"
    }

    private val timerExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "vault-autolock-timer").apply { isDaemon = true }
    }

    @Volatile
    private var scheduledLock: ScheduledFuture<*>? = null

    @Volatile
    private var backgroundedAtMs: Long = 0L

    @Volatile
    private var pendingImmediateLock: Boolean = false

    override fun onStop(owner: LifecycleOwner) {
        cancelScheduledLock()
        if (!VaultManager.isVaultEnabled(context) || !VaultManager.isUnlocked()) {
            return
        }

        // Do not lock or start the lock timer mid-OAuth browser flow or document picker import/export
        if (VaultManager.isExternalFlowActive) {
            timerExecutor.execute { syncVaultBestEffort() }
            FLog.d(TAG, "onStop: external flow active, pausing auto-lock timer")
            backgroundedAtMs = 0L
            pendingImmediateLock = false
            return
        }

        val timeout = VaultManager.getAutoLockTimeoutMs(context)
        if (timeout == 0L) {
            // Mark immediate lock synchronously so a quick return to foreground cannot bypass it,
            // while executing fsync / DB vacuum off the main thread to avoid ANRs.
            backgroundedAtMs = 0L
            pendingImmediateLock = true
            scheduledLock = timerExecutor.schedule({
                if (!VaultManager.isExternalFlowActive && VaultManager.isVaultEnabled(context) && VaultManager.isUnlocked()) {
                    VaultManager.lock(context, "autolock_immediate")
                }
                pendingImmediateLock = false
            }, 0L, TimeUnit.MILLISECONDS)
        } else {
            pendingImmediateLock = false
            timerExecutor.execute { syncVaultBestEffort() }
            backgroundedAtMs = SystemClock.elapsedRealtime()
            if (timeout > 0L) {
                scheduledLock = timerExecutor.schedule({
                    if (!VaultManager.isExternalFlowActive && VaultManager.isVaultEnabled(context) && VaultManager.isUnlocked()) {
                        VaultManager.lock(context, "autolock_bg_timer_${timeout}ms")
                    }
                }, timeout, TimeUnit.MILLISECONDS)
            }
            FLog.d(TAG, "onStop: app backgrounded, timeoutMs=%d", timeout)
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        cancelScheduledLock()
        if (!VaultManager.isVaultEnabled(context) || !VaultManager.isUnlocked()) {
            backgroundedAtMs = 0L
            pendingImmediateLock = false
            return
        }
        if (pendingImmediateLock) {
            pendingImmediateLock = false
            backgroundedAtMs = 0L
            VaultManager.markPendingLock()
            timerExecutor.execute {
                VaultManager.lock(context, "autolock_immediate_resume")
            }
            return
        }
        if (VaultManager.isExternalFlowActive) {
            FLog.d(TAG, "onStart: returning from external flow, skipping auto-lock")
            backgroundedAtMs = 0L
            return
        }
        val timeout = VaultManager.getAutoLockTimeoutMs(context)
        if (timeout < 0L || backgroundedAtMs == 0L) {
            backgroundedAtMs = 0L
            return
        }
        val elapsed = SystemClock.elapsedRealtime() - backgroundedAtMs
        if (elapsed >= timeout) {
            VaultManager.markPendingLock()
            timerExecutor.execute {
                VaultManager.lock(context, "autolock_timeout_${elapsed}ms")
            }
        } else {
            FLog.d(TAG, "onStart: resuming unlocked (elapsed=%dms < timeout=%dms)", elapsed, timeout)
        }
        backgroundedAtMs = 0L
    }

    private fun cancelScheduledLock() {
        scheduledLock?.cancel(false)
        scheduledLock = null
    }

    private fun syncVaultBestEffort() {
        // Always persist latest rclone.conf (e.g. refreshed OAuth tokens) & tasks before background kill.
        // Wrap in try/catch so a transient I/O or DB issue during transition never crashes the process.
        try {
            VaultManager.syncRcloneConfToVault(context)
        } catch (e: Exception) {
            FLog.e(TAG, "onStop: failed to sync rclone.conf to vault", e)
        }
        try {
            VaultManager.syncTasksToVault(context)
        } catch (e: Exception) {
            FLog.e(TAG, "onStop: failed to sync tasks to vault", e)
        }
        try {
            VaultManager.syncPrefsToVault(context)
        } catch (e: Exception) {
            FLog.e(TAG, "onStop: failed to sync prefs to vault", e)
        }
    }
}
