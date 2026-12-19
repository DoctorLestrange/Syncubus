package ca.pkay.rcloneexplorer

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.view.WindowManager
import androidx.lifecycle.ProcessLifecycleOwner
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.security.VaultSessionGuard

class SyncubusApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        // If process previously crashed/died while unlocked, ensure no plaintext rclone.conf lingers.
        VaultManager.wipeOrphanedPlaintextIfLocked(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(VaultSessionGuard(this))

        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                applySecureWindowFlag(activity)
            }

            override fun onActivityResumed(activity: Activity) {
                applySecureWindowFlag(activity)
            }

            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    private fun applySecureWindowFlag(activity: Activity) {
        if (VaultManager.isFlagSecureEnabled(this) || VaultManager.isLocked(this)) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
