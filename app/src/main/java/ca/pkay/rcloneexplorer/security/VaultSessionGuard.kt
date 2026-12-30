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

        val now = SystemClock.elapsedRealtime()
        // If an external flow (OAuth, document picker, biometric prompt) is active, still record
        // backgroundedAtMs and schedule a fallback lock at the flow's grace deadline so expiring
        // in the background can never bypass auto-lock.
        val externalDeadline = VaultManager.getExternalFlowDeadlineMs()
        if (externalDeadline > now) {
            timerExecutor.execute { syncVaultBestEffort() }
            pendingImmediateLock = false
            backgroundedAtMs = now
            val gen = VaultManager.currentSessionGeneration()
            val delayMs = (externalDeadline - now).coerceAtLeast(1_000L)
            scheduledLock = timerExecutor.schedule({
                if (!VaultManager.isExternalFlowActive &&
                    VaultManager.isVaultEnabled(context) &&
                    VaultManager.isUnlocked() &&
                    VaultManager.currentSessionGeneration() == gen
                ) {
                    VaultManager.lock(context, "autolock_external_flow_expired")
                }
            }, delayMs, TimeUnit.MILLISECONDS)
            FLog.d(TAG, "onStop: external flow active, fallback lock scheduled in %dms", delayMs)
            return
        }

        val timeout = VaultManager.getAutoLockTimeoutMs(context)
        val gen = VaultManager.currentSessionGeneration()
        if (timeout == 0L) {
            // Mark immediate lock synchronously so a quick return to foreground cannot bypass it,
            // while executing fsync / DB vacuum off the main thread to avoid ANRs.
            backgroundedAtMs = 0L
            pendingImmediateLock = true
            VaultManager.markPendingLock()
            scheduledLock = timerExecutor.schedule({
                if (!VaultManager.isExternalFlowActive &&
                    VaultManager.isVaultEnabled(context) &&
                    VaultManager.isUnlocked() &&
                    VaultManager.currentSessionGeneration() == gen
                ) {
                    VaultManager.lock(context, "autolock_immediate")
                } else if (VaultManager.isUnlocked() && VaultManager.currentSessionGeneration() == gen) {
                    VaultManager.clearPendingLock()
                }
                pendingImmediateLock = false
            }, 0L, TimeUnit.MILLISECONDS)
        } else {
            pendingImmediateLock = false
            timerExecutor.execute { syncVaultBestEffort() }
            backgroundedAtMs = now
            if (timeout > 0L) {
                scheduledLock = timerExecutor.schedule({
                    if (!VaultManager.isExternalFlowActive &&
                        VaultManager.isVaultEnabled(context) &&
                        VaultManager.isUnlocked() &&
                        VaultManager.currentSessionGeneration() == gen
                    ) {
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
        val gen = VaultManager.currentSessionGeneration()
        if (pendingImmediateLock) {
            pendingImmediateLock = false
            backgroundedAtMs = 0L
            VaultManager.markPendingLock()
            timerExecutor.execute {
                if (VaultManager.currentSessionGeneration() == gen) {
                    VaultManager.lock(context, "autolock_immediate_resume")
                }
            }
            return
        }
        if (VaultManager.isExternalFlowActive) {
            FLog.d(TAG, "onStart: returning from active external flow, skipping auto-lock")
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
                if (VaultManager.currentSessionGeneration() == gen) {
                    VaultManager.lock(context, "autolock_timeout_${elapsed}ms")
                }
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
