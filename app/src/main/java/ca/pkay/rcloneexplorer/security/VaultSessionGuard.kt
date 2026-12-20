package ca.pkay.rcloneexplorer.security

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * Automatically locks the password vault after the configured background timeout.
 */
class VaultSessionGuard(private val context: Context) : DefaultLifecycleObserver {

    @Volatile
    private var backgroundedAtMs: Long = 0L

    override fun onStop(owner: LifecycleOwner) {
        if (!VaultManager.isVaultEnabled(context) || !VaultManager.isUnlocked()) {
            return
        }
        // Always persist latest rclone.conf (e.g. refreshed OAuth tokens) & tasks before background kill
        VaultManager.syncRcloneConfToVault(context)
        VaultManager.syncTasksToVault(context)
        VaultManager.syncPrefsToVault(context)

        // Do not lock mid-OAuth browser flow or document picker import/export
        if (VaultManager.isExternalFlowActive) {
            backgroundedAtMs = System.currentTimeMillis()
            return
        }

        val timeout = VaultManager.getAutoLockTimeoutMs(context)
        if (timeout == 0L) {
            VaultManager.lock(context)
            backgroundedAtMs = 0L
        } else {
            backgroundedAtMs = System.currentTimeMillis()
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        if (!VaultManager.isVaultEnabled(context) || !VaultManager.isUnlocked()) {
            backgroundedAtMs = 0L
            return
        }
        val timeout = VaultManager.getAutoLockTimeoutMs(context)
        if (timeout < 0L || backgroundedAtMs == 0L) {
            backgroundedAtMs = 0L
            return
        }
        val elapsed = System.currentTimeMillis() - backgroundedAtMs
        if (elapsed >= timeout) {
            VaultManager.lock(context)
        }
        backgroundedAtMs = 0L
    }
}
