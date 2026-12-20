package ca.pkay.rcloneexplorer.security

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import ca.pkay.rcloneexplorer.util.FLog

/**
 * Automatically locks the password vault after the configured background timeout.
 */
class VaultSessionGuard(private val context: Context) : DefaultLifecycleObserver {

    companion object {
        private const val TAG = "VaultSessionGuard"
    }

    @Volatile
    private var backgroundedAtMs: Long = 0L

    override fun onStop(owner: LifecycleOwner) {
        if (!VaultManager.isVaultEnabled(context) || !VaultManager.isUnlocked()) {
            return
        }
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

        // Do not lock or start the lock timer mid-OAuth browser flow or document picker import/export
        if (VaultManager.isExternalFlowActive) {
            FLog.d(TAG, "onStop: external flow active, pausing auto-lock timer")
            backgroundedAtMs = 0L
            return
        }

        val timeout = VaultManager.getAutoLockTimeoutMs(context)
        if (timeout == 0L) {
            VaultManager.lock(context, "autolock_immediate")
            backgroundedAtMs = 0L
        } else {
            backgroundedAtMs = SystemClock.elapsedRealtime()
            FLog.d(TAG, "onStop: app backgrounded, timeoutMs=%d", timeout)
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        if (!VaultManager.isVaultEnabled(context) || !VaultManager.isUnlocked()) {
            backgroundedAtMs = 0L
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
            VaultManager.lock(context, "autolock_timeout_${elapsed}ms")
        } else {
            FLog.d(TAG, "onStart: resuming unlocked (elapsed=%dms < timeout=%dms)", elapsed, timeout)
        }
        backgroundedAtMs = 0L
    }
}
