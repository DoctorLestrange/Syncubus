package ca.pkay.rcloneexplorer.Services

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.BroadcastReceivers.TriggerReciever
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.notifications.AppErrorNotificationManager
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.NotificationUtils
import ca.pkay.rcloneexplorer.util.PermissionManager
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import java.util.Calendar

class TriggerService() : Service() {
    private lateinit var serviceContext: Context

    constructor(context: Context) : this() {
        this.serviceContext = context.applicationContext
    }

    fun queueTrigger() {
        if (VaultManager.isLocked(serviceContext)) return
        val triggers = DatabaseHandler.getInstance(serviceContext).allTrigger
        for (t in triggers) {
            queueSingleTrigger(t)
        }
    }

    fun queueSingleTrigger(trigger: Trigger) {
        if (!trigger.isEnabled) {
            cancelTrigger(trigger.id)
            return
        }
        if (trigger.type == Trigger.TRIGGER_TYPE_SCHEDULE) {
            queueSingleScheduleTrigger(trigger)
        } else {
            queueSingleIntervalTrigger(trigger)
        }
    }

    @SuppressLint("ScheduleExactAlarm")
    private fun queueSingleScheduleTrigger(trigger: Trigger) {
        if (!trigger.isEnabled) return
        val now = System.currentTimeMillis()
        val calendar = Calendar.getInstance().apply {
            timeInMillis = now
            val minutes = trigger.time
            set(Calendar.HOUR_OF_DAY, minutes / 60)
            set(Calendar.MINUTE, minutes % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now + 1000L) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        val timeToTrigger = calendar.timeInMillis

        val am = serviceContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = getIntent(trigger.id)
        am.cancel(pi)

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(serviceContext)
        val allowWhileIdle = sharedPreferences.getBoolean(
            serviceContext.getString(R.string.shared_preferences_allow_sync_trigger_while_idle),
            true
        )

        if (PermissionManager(serviceContext).grantedAlarms()) {
            try {
                if (allowWhileIdle) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, timeToTrigger, pi)
                } else {
                    am.setExact(AlarmManager.RTC_WAKEUP, timeToTrigger, pi)
                }
            } catch (e: SecurityException) {
                Log.e("TriggerService", "Exact alarm permission revoked before scheduling", e)
                AppErrorNotificationManager(serviceContext).showNotification()
            }
        } else {
            AppErrorNotificationManager(serviceContext).showNotification()
        }
    }

    private fun queueSingleIntervalTrigger(trigger: Trigger) {
        if (!trigger.isEnabled) return
        val intervalMillis = trigger.time * 60L * 1000L
        if (intervalMillis <= 0L) return

        val am = serviceContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = getIntent(trigger.id)
        am.cancel(pi)
        am.setInexactRepeating(
            AlarmManager.RTC_WAKEUP,
            System.currentTimeMillis() + intervalMillis,
            intervalMillis,
            pi
        )
    }

    fun cancelTrigger(triggerID: Long) {
        val am = serviceContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        am.cancel(getIntent(triggerID))
    }

    internal fun startTask(trigger: Trigger) {
        if (!trigger.isEnabled) {
            cancelTrigger(trigger.id)
            return
        }
        if (trigger.type == Trigger.TRIGGER_TYPE_SCHEDULE) {
            val day = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 2
            val skipBecauseOfWeekday = if (day == -1) {
                !trigger.isEnabledAtDay(6)
            } else {
                !trigger.isEnabledAtDay(day)
            }
            if (skipBecauseOfWeekday) return
        }
        SyncManager(serviceContext).queue(trigger)
    }

    private fun getIntent(triggerId: Long): PendingIntent {
        val i = Intent(serviceContext, TriggerReciever::class.java).apply {
            action = TRIGGER_RECIEVE
            putExtra(TRIGGER_ID, triggerId)
        }
        return PendingIntent.getBroadcast(
            serviceContext,
            triggerId.toInt(),
            i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotification()
        if (intent == null) {
            @Suppress("DEPRECATION")
            stopForeground(true)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val id = intent.getLongExtra(TRIGGER_ID, -1L)
        serviceContext = baseContext

        if (VaultManager.isLocked(serviceContext)) {
            createNotificationChannel()
            val lockedNotification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.vault_locked_notification_title))
                .setContentText(getString(R.string.vault_locked_notification_text))
                .setSmallIcon(R.drawable.ic_stat_syncubus)
                .setAutoCancel(true)
                .build()
            NotificationUtils.createNotification(serviceContext, SERVICE_NOTIFICATION_ID + 1, lockedNotification)
            @Suppress("DEPRECATION")
            stopForeground(true)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val t = DatabaseHandler.getInstance(serviceContext).getTrigger(id)
        if (t == null || !t.isEnabled) {
            if (id != -1L) cancelTrigger(id)
            @Suppress("DEPRECATION")
            stopForeground(true)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        startTask(t)
        queueSingleTrigger(t)
        @Suppress("DEPRECATION")
        stopForeground(true)
        stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotification() {
        createNotificationChannel()
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle(getText(R.string.notification_triggerservice_title))
                .setContentText(getText(R.string.notification_triggerservice_description))
                .setSmallIcon(R.drawable.ic_stat_syncubus)
                .build()
        } else {
            @Suppress("DEPRECATION")
            NotificationCompat.Builder(this)
                .setContentTitle(getText(R.string.notification_triggerservice_title))
                .setContentText(getText(R.string.notification_triggerservice_description))
                .setSmallIcon(R.drawable.ic_stat_syncubus)
                .build()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(SERVICE_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(SERVICE_NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_triggerservice_title),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_triggerservice_description)
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    companion object {
        @JvmField var TRIGGER_RECIEVE = "TRIGGER_RECIEVE"
        @JvmField var TRIGGER_ID = "TRIGGER_ID"
        @JvmField var CHANNEL_ID = "CHANNEL_ID"
        @JvmField var SERVICE_NOTIFICATION_ID = 42
    }
}
