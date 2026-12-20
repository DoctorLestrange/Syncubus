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

        Log.e(TAG, "Recieved start signal!")

        if (VaultManager.isLocked(this)) {
            Toast.makeText(this, getString(R.string.vault_locked_notification_title), Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        if (intent?.action == TASK_SYNC_ACTION) {
            Log.d(TAG, "Received valid intent.")
            if (intent.hasExtra(EXTRA_TASK_ID)) {
                val id = intent.getLongExtra(EXTRA_TASK_ID, -1L)
                if (id != -1L) {
                    SyncManager(this.baseContext).queue(id)
                    Toast.makeText(this, getString(R.string.shortcut_start_service), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, getString(R.string.shortcut_missing_id), Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(this, getString(R.string.shortcut_missing_id), Toast.LENGTH_SHORT).show()
            }
        }

        Log.e(TAG, "Finish up.")
        finish()
    }
}