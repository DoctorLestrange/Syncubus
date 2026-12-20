package ca.pkay.rcloneexplorer.Services

import android.app.IntentService
import android.content.Intent
import android.util.Log
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import de.felixnuesse.extract.extensions.tag


/**
 * This service is only meant to provide other apps
 * the ability to start a task.
 * Do not actually implement any sync changes, they only belong in the SyncManager/Worker!
 */
class SyncService: IntentService("ca.pkay.rcexplorer.SYNC_SERCVICE"){
    override fun onHandleIntent(intent: Intent?) {
        if(intent == null){
            return
        }

        if (VaultManager.isLocked(this)) {
            return
        }

        val action = intent.action
        val taskId = when (val raw = intent.extras?.get("task")) {
            is Int -> raw.toLong()
            is Long -> raw
            else -> -1L
        }
        // Todo: Allow SyncWorker to run in silent mode, or remove this!
        val silentRun = intent.getBooleanExtra("notification", true)

        if ("START_TASK" == action && taskId != -1L) {
            val task = DatabaseHandler(this).getTask(taskId)
            if (task != null) {
                SyncManager(this).queue(task)
            }
        }
    }
}