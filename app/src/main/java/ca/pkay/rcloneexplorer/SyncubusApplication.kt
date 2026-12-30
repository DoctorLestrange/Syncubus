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
import java.lang.ref.WeakReference
import java.util.Collections

class SyncubusApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        ca.pkay.rcloneexplorer.util.ThemeEngine.applyNightMode(this)
        // If process previously crashed/died while unlocked, ensure no plaintext rclone.conf/logs linger
        // before starting the async crash-log-recovery thread.
        VaultManager.wipeOrphanedPlaintextIfLocked(this)
        installCrashRecorder()
        // Clear any legacy persisted SafDAV password left by earlier versions.
        io.github.x0b.safdav.SafAccessProvider.isLockedPredicate = { VaultManager.isLocked(this) }
        io.github.x0b.safdav.SafAccessProvider.clearLegacyPersistedAuth(this)
        // Remove stale cached APK installers if left over from a previous update.
        pruneStaleUpdatesCache()
        ProcessLifecycleOwner.get().lifecycle.addObserver(VaultSessionGuard(this))

        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                liveActivities.add(WeakReference(activity))
                applySecureWindowFlag(activity)
            }

            override fun onActivityStarted(activity: Activity) {
                enforceLockAndSecureFlag(activity)
            }

            override fun onActivityResumed(activity: Activity) {
                enforceLockAndSecureFlag(activity)
            }

            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) {
                liveActivities.removeAll { ref ->
                    val a = ref.get()
                    a == null || a === activity
                }
            }
        })
    }

    private fun enforceLockAndSecureFlag(activity: Activity) {
        val locked = VaultManager.isLocked(this@SyncubusApplication)
        applySecureWindowFlag(activity, locked)
        if (activity.isFinishing || activity.isDestroyed) {
            return
        }
        // Enforce vault lock across every screen (including split-screen started panes).
        if (activity !is VaultUnlockActivity
            && activity !is OnboardingActivity
            && activity !is ShortcutServiceActivity
            && locked
        ) {
            val intent = Intent(activity, VaultUnlockActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            activity.startActivity(intent)
        }
    }

    private fun pruneStaleUpdatesCache() {
        val updatesDir = File(cacheDir, "updates")
        if (!updatesDir.exists()) return
        val cutoff = System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L
        updatesDir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".part") || file.lastModified() < cutoff) {
                file.delete()
            }
        }
    }

    private fun installCrashRecorder() {
        val maxCrashBytes = 16 * 1024
        val crashFile = File(filesDir, "last_crash.txt")
        if (crashFile.exists()) {
            val appCtx = applicationContext
            Thread({
                try {
                    val report = crashFile.inputStream().bufferedReader(Charsets.UTF_8).use { reader ->
                        val buf = CharArray(maxCrashBytes)
                        val read = reader.read(buf)
                        if (read > 0) String(buf, 0, read) else ""
                    }
                    if (BuildConfig.DEBUG) {
                        android.util.Log.e("SyncubusApp", "Recovered from previous uncaught crash:\n$report")
                    }
                    if (!VaultManager.isLocked(appCtx)) {
                        val sanitized = ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(report)
                        val logsEnabled = androidx.preference.PreferenceManager.getDefaultSharedPreferences(appCtx)
                            .getBoolean(appCtx.getString(R.string.pref_key_logs), false)
                        if (logsEnabled) {
                            Log2File(appCtx).log("CRASH:\n$sanitized")
                        }
                        SyncLog.error(appCtx, "Crash recovered", sanitized.take(4000))
                    }
                    crashFile.delete()
                } catch (_: Exception) {
                }
            }, "crash-log-recovery").apply {
                isDaemon = true
                start()
            }
        }
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                if (!VaultManager.isVaultEnabled(applicationContext)) {
                    val sw = StringWriter()
                    PrintWriter(sw).use { throwable.printStackTrace(it) }
                    val sanitized = ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(
                        "Thread: ${thread.name}\n$sw"
                    )
                    crashFile.writeText(sanitized.take(maxCrashBytes))
                }
            } catch (_: Exception) {
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    private fun applySecureWindowFlag(activity: Activity, locked: Boolean = VaultManager.isLocked(this)) {
        if (activity is VaultUnlockActivity || VaultManager.isFlagSecureEnabled(this) || locked) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    companion object {
        private val liveActivities: MutableList<WeakReference<Activity>> =
            Collections.synchronizedList(ArrayList())

        @JvmStatic
        fun enforceSecureFlagOnLiveActivities() {
            val main = android.os.Handler(android.os.Looper.getMainLooper())
            main.post {
                val snapshot = synchronized(liveActivities) { ArrayList(liveActivities) }
                for (ref in snapshot) {
                    val activity = ref.get() ?: continue
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }
            }
        }
    }
}
