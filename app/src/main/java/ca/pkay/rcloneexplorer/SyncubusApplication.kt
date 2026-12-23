package ca.pkay.rcloneexplorer

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.lifecycle.ProcessLifecycleOwner
import ca.pkay.rcloneexplorer.Activities.OnboardingActivity
import ca.pkay.rcloneexplorer.Activities.ShortcutServiceActivity
import ca.pkay.rcloneexplorer.Activities.VaultUnlockActivity
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.security.VaultSessionGuard
import ca.pkay.rcloneexplorer.util.SyncLog
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

class SyncubusApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        installCrashRecorder()
        // If process previously crashed/died while unlocked, ensure no plaintext rclone.conf lingers.
        VaultManager.wipeOrphanedPlaintextIfLocked(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(VaultSessionGuard(this))

        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                applySecureWindowFlag(activity)
            }

            override fun onActivityResumed(activity: Activity) {
                applySecureWindowFlag(activity)
                if (activity.isFinishing || activity.isDestroyed) {
                    return
                }
                // Enforce vault lock across every screen (e.g. Settings, GlobalSearch, TaskActivity)
                if (activity !is VaultUnlockActivity
                    && activity !is OnboardingActivity
                    && activity !is ShortcutServiceActivity
                    && VaultManager.isLocked(this@SyncubusApplication)
                ) {
                    val intent = Intent(activity, VaultUnlockActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                    activity.startActivity(intent)
                }
            }

            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    private fun installCrashRecorder() {
        val maxCrashBytes = 16 * 1024
        val crashFile = File(filesDir, "last_crash.txt")
        if (crashFile.exists()) {
            try {
                val report = crashFile.inputStream().bufferedReader(Charsets.UTF_8).use { reader ->
                    val buf = CharArray(maxCrashBytes)
                    val read = reader.read(buf)
                    if (read > 0) String(buf, 0, read) else ""
                }
                android.util.Log.e("SyncubusApp", "Recovered from previous uncaught crash:\n$report")
                val logsEnabled = androidx.preference.PreferenceManager.getDefaultSharedPreferences(this)
                    .getBoolean(getString(R.string.pref_key_logs), false)
                if (logsEnabled) {
                    Log2File(this).log("CRASH:\n$report")
                }
                SyncLog.error(this, "Crash recovered", report.take(4000))
                crashFile.delete()
            } catch (_: Exception) {
            }
        }
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                PrintWriter(sw).use { throwable.printStackTrace(it) }
                crashFile.writeText(("Thread: ${thread.name}\n${sw}").take(maxCrashBytes))
            } catch (_: Exception) {
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    private fun applySecureWindowFlag(activity: Activity) {
        if (activity is VaultUnlockActivity || VaultManager.isFlagSecureEnabled(this) || VaultManager.isLocked(this)) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
