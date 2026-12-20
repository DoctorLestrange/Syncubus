package ca.pkay.rcloneexplorer.Services

import android.app.Service
import android.content.Intent
import android.os.IBinder
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.workmanager.SyncManager

/**
 * This service is only meant to provide other apps
 * the ability to start a task.
 * Do not actually implement any sync changes, they only belong in the SyncManager/Worker!
 */
class SyncService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null && !VaultManager.isLocked(applicationContext)) {
            val action = intent.action
            @Suppress("DEPRECATION")
            val taskId = when (val raw = intent.extras?.get("task")) {
                is Int -> raw.toLong()
                is Long -> raw
                else -> -1L
            }
            if ("START_TASK" == action && taskId != -1L) {
                val appCtx = applicationContext
                val db = DatabaseHandler(appCtx)
                val task = try {
                    db.getTask(taskId)
                } finally {
                    db.close()
                }
                if (task != null) {
                    SyncManager(appCtx).queue(task)
                }
            }
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }
}
