package ca.pkay.rcloneexplorer.BroadcastReceivers

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.NotificationUtils

class TriggerReciever : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null || intent.action != TriggerService.TRIGGER_RECIEVE) {
            return
        }
        val id = intent.getLongExtra(TriggerService.TRIGGER_ID, -1L)
        if (id == -1L) {
            return
        }
        val appCtx = context.applicationContext
        val pendingResult = goAsync()
        // Dispatch directly via WorkManager instead of calling startForegroundService(), which
        // Android 12-14+ rejects for inexact repeating alarms fired in the background.
        Thread({
            try {
                if (VaultManager.isLocked(appCtx)) {
                    ensureChannel(appCtx)
                    val lockedNotification = NotificationCompat.Builder(appCtx, TriggerService.CHANNEL_ID)
                        .setContentTitle(appCtx.getString(R.string.vault_locked_notification_title))
                        .setContentText(appCtx.getString(R.string.vault_locked_notification_text))
                        .setSmallIcon(R.drawable.ic_stat_syncubus)
                        .setAutoCancel(true)
                        .build()
                    NotificationUtils.createNotification(
                        appCtx,
                        TriggerService.SERVICE_NOTIFICATION_ID + 1,
                        lockedNotification
                    )
                    return@Thread
                }
                val trigger = DatabaseHandler.getInstance(appCtx).getTrigger(id)
                if (trigger != null) {
                    val triggerService = TriggerService(appCtx)
                    if (!trigger.isEnabled) {
                        triggerService.cancelTrigger(trigger.id)
                    } else {
                        triggerService.startTask(trigger)
                        triggerService.queueSingleTrigger(trigger)
                    }
                }
            } catch (e: Exception) {
                FLog.e(TAG, "Failed to handle trigger $id", e)
            } finally {
                pendingResult.finish()
            }
        }, "syncubus-trigger").apply {
            isDaemon = true
            start()
        }
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                TriggerService.CHANNEL_ID,
                context.getString(R.string.notification_triggerservice_title),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.notification_triggerservice_description)
            }
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val TAG = "TriggerReciever"
    }
}
