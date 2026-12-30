package ca.pkay.rcloneexplorer.Activities

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Base64
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.security.InternalIntentGuard
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import ca.pkay.rcloneexplorer.workmanager.SyncWorker.Companion.EXTRA_TASK_ID
import ca.pkay.rcloneexplorer.workmanager.SyncWorker.Companion.TASK_SYNC_ACTION
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom

class ShortcutServiceActivity : AppCompatActivity() {

    private val TAG = "ShortcutServiceActivity"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        moveTaskToBack(true)

        FLog.d(TAG, "Received start signal")

        if (VaultManager.isLocked(this)) {
            Toast.makeText(this, getString(R.string.vault_locked_notification_title), Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val allowExternal = androidx.preference.PreferenceManager.getDefaultSharedPreferences(this)
            .getBoolean("pref_allow_external_tasks", false)
        val isOwnPinnedShortcut = isValidShortcutToken(this, intent)
        if (intent?.action == TASK_SYNC_ACTION) {
            if (!allowExternal && !isOwnPinnedShortcut) {
                Toast.makeText(this, getString(R.string.shortcut_external_blocked), Toast.LENGTH_LONG).show()
            } else {
                FLog.d(TAG, "Received valid intent")
                val id = InternalIntentGuard.getLongExtraSafe(intent, EXTRA_TASK_ID, -1L)
                if (id > 0L) {
                    SyncManager(this.baseContext).queue(id)
                    Toast.makeText(this, getString(R.string.shortcut_start_service), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, getString(R.string.shortcut_missing_id), Toast.LENGTH_SHORT).show()
                }
            }
        }

        FLog.d(TAG, "Finish up")
        finish()
    }

    companion object {
        private const val PREFS_NAME = "syncubus_shortcut_auth"
        private const val KEY_TOKEN = "pinned_shortcut_token"
        const val EXTRA_SHORTCUT_TOKEN = "ca.pkay.rcloneexplorer.EXTRA_SHORTCUT_TOKEN"

        @JvmStatic
        @Synchronized
        fun getOrCreateShortcutToken(context: Context): String {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val existing = prefs.getString(KEY_TOKEN, null)
            if (!existing.isNullOrEmpty()) return existing
            val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val token = Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)
            prefs.edit().putString(KEY_TOKEN, token).commit()
            return token
        }

        @JvmStatic
        fun isValidShortcutToken(context: Context, intent: Intent?): Boolean {
            if (intent == null) return false
            val supplied = InternalIntentGuard.getStringExtraSafe(intent, EXTRA_SHORTCUT_TOKEN) ?: return false
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val expected = prefs.getString(KEY_TOKEN, null) ?: return false
            return MessageDigest.isEqual(
                expected.toByteArray(StandardCharsets.UTF_8),
                supplied.toByteArray(StandardCharsets.UTF_8)
            )
        }
    }
}