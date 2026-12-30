package ca.pkay.rcloneexplorer.Activities

import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import ca.pkay.rcloneexplorer.workmanager.SyncWorker.Companion.EXTRA_TASK_ID
import ca.pkay.rcloneexplorer.workmanager.SyncWorker.Companion.TASK_SYNC_ACTION

class ShortcutServiceActivity : AppCompatActivity() {

    private val TAG = "ShortcutServiceActivity"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        moveTaskToBack(true)

        ca.pkay.rcloneexplorer.util.FLog.d(TAG, "Received start signal")

        if (VaultManager.isLocked(this)) {
            Toast.makeText(this, getString(R.string.vault_locked_notification_title), Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val allowExternal = androidx.preference.PreferenceManager.getDefaultSharedPreferences(this)
            .getBoolean("pref_allow_external_tasks", false)
        if (intent?.action == TASK_SYNC_ACTION && allowExternal) {
            ca.pkay.rcloneexplorer.util.FLog.d(TAG, "Received valid intent")
            val id = ca.pkay.rcloneexplorer.security.InternalIntentGuard.getLongExtraSafe(intent, EXTRA_TASK_ID, -1L)
            if (id > 0L) {
                SyncManager(this.baseContext).queue(id)
                Toast.makeText(this, getString(R.string.shortcut_start_service), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, getString(R.string.shortcut_missing_id), Toast.LENGTH_SHORT).show()
            }
        }

        ca.pkay.rcloneexplorer.util.FLog.d(TAG, "Finish up")
        finish()
    }
}