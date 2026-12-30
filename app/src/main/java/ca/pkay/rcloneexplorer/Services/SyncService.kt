package ca.pkay.rcloneexplorer.Services

import android.app.Service
import android.content.Intent
import android.os.BadParcelableException
import android.os.IBinder
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import java.util.concurrent.Executors

/**
 * This service is only meant to provide other apps
 * the ability to start a task.
 * Do not actually implement any sync changes, they only belong in the SyncManager/Worker!
 */
class SyncService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val allowExternal = androidx.preference.PreferenceManager.getDefaultSharedPreferences(applicationContext)
            .getBoolean("pref_allow_external_tasks", false)
        if (intent != null && allowExternal && !VaultManager.isLocked(applicationContext)) {
            val action = intent.action
            val taskId = try {
                val longVal = intent.getLongExtra("task", -1L)
                if (longVal != -1L) longVal else intent.getIntExtra("task", -1).toLong()
            } catch (_: BadParcelableException) {
                -1L
            } catch (_: RuntimeException) {
                -1L
            }
            if ("START_TASK" == action && taskId > 0L) {
                val appCtx = applicationContext
                executor.execute {
                    try {
                        if (VaultManager.isLocked(appCtx)) return@execute
                        val task = DatabaseHandler.getInstance(appCtx).getTask(taskId)
                        if (task != null) {
                            SyncManager(appCtx).queue(task)
                        }
                    } finally {
                        stopSelf(startId)
                    }
                }
                return START_NOT_STICKY
            }
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }

    companion object {
        private val executor = Executors.newSingleThreadExecutor()
    }
}
