package de.felixnuesse.extract.notifications

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.PermissionManager
import de.felixnuesse.extract.extensions.tag
import de.felixnuesse.extract.updates.UpdateUserchoiceReceiver
import de.felixnuesse.extract.updates.UpdateUserchoiceReceiver.Companion.ACTION_DOWNLOAD
import de.felixnuesse.extract.updates.UpdateUserchoiceReceiver.Companion.ACTION_IGNORE
import de.felixnuesse.extract.updates.UpdateUserchoiceReceiver.Companion.EXTRA_APK_NAME
import de.felixnuesse.extract.updates.UpdateUserchoiceReceiver.Companion.EXTRA_APK_URL
import de.felixnuesse.extract.updates.UpdateUserchoiceReceiver.Companion.EXTRA_CHECKSUMS_URL
import de.felixnuesse.extract.updates.UpdateUserchoiceReceiver.Companion.EXTRA_TAG_NAME
import de.felixnuesse.extract.updates.UpdateUserchoiceReceiver.Companion.EXTRA_VERSION
import de.felixnuesse.extract.updates.UpdateUserchoiceReceiver.Companion.IGNORE_VERSION_EXTRA


class AppUpdateNotification(private var mContext: Context) {

    companion object {
        var NOTIFICATION_CHANNEL_ID = "NOTIFICATION_CHANNEL_ID"
        var NOTIFICATION_ID = 63598
        const val NOTIFICATION_ID_READY = 63599
        const val NOTIFICATION_ID_FAILED = 63600
    }

    @SuppressLint("MissingPermission") // Handled by PermissionManager
    fun showNotification(
        version: String,
        tagName: String? = null,
        apkName: String? = null,
        apkUrl: String? = null,
        checksumsUrl: String? = null
    ) {
        createNotificationChannel()
        val openAppIntent = Intent(mContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            mContext,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(mContext, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_syncubus)
            .setContentTitle(mContext.getString(R.string.app_update_notification_title))
            .setContentText(mContext.getString(R.string.app_update_notification_description, version))
            .setContentIntent(contentIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(
                R.drawable.ic_twotone_cancel_24,
                mContext.getString(R.string.app_updates_notification_action_ignore),
                getIgnoreVersionIntent(version)
            )
            .addAction(
                R.drawable.ic_check,
                mContext.getString(R.string.app_updates_notification_action_apply),
                getApplyIntent(version, tagName, apkName, apkUrl, checksumsUrl)
            )
            .setAutoCancel(true)

        val notificationManager = NotificationManagerCompat.from(mContext)

        if (PermissionManager(mContext).grantedNotifications()) {
            notificationManager.notify(NOTIFICATION_ID, builder.build())
        } else {
            Log.e(tag(), "We don't have notification permission!")
        }
    }

    @SuppressLint("MissingPermission") // Handled by PermissionManager
    fun showReadyToInstallNotification(
        version: String,
        installPendingIntent: PendingIntent,
        needsInstallPermission: Boolean
    ) {
        createNotificationChannel()
        val textRes = if (needsInstallPermission) {
            R.string.app_update_ready_grant_permission
        } else {
            R.string.app_update_ready_description
        }
        val builder = NotificationCompat.Builder(mContext, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_syncubus)
            .setContentTitle(mContext.getString(R.string.app_update_ready_title, version))
            .setContentText(mContext.getString(textRes))
            .setContentIntent(installPendingIntent)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)

        if (PermissionManager(mContext).grantedNotifications()) {
            NotificationManagerCompat.from(mContext).notify(NOTIFICATION_ID_FAILED, builder.build())
        }
    }

    @SuppressLint("MissingPermission") // Handled by PermissionManager
    fun showDownloadFailedNotification(version: String) {
        createNotificationChannel()
        val builder = NotificationCompat.Builder(mContext, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_syncubus)
            .setContentTitle(mContext.getString(R.string.app_update_failed_title))
            .setContentText(mContext.getString(R.string.app_update_failed_description, version))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)

        if (PermissionManager(mContext).grantedNotifications()) {
            NotificationManagerCompat.from(mContext).notify(NOTIFICATION_ID_FAILED, builder.build())
        }
    }

    private fun getIgnoreVersionIntent(version: String): PendingIntent {
        val ignoreIntent = Intent(mContext, UpdateUserchoiceReceiver::class.java)
        ignoreIntent.setAction(ACTION_IGNORE)
        ignoreIntent.putExtra(IGNORE_VERSION_EXTRA, version)
        return PendingIntent.getBroadcast(
            mContext,
            1,
            ignoreIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun getApplyIntent(
        version: String,
        tagName: String?,
        apkName: String?,
        apkUrl: String?,
        checksumsUrl: String?
    ): PendingIntent {
        val downloadIntent = Intent(mContext, UpdateUserchoiceReceiver::class.java).apply {
            action = ACTION_DOWNLOAD
            putExtra(EXTRA_VERSION, version)
            tagName?.let { putExtra(EXTRA_TAG_NAME, it) }
            apkName?.let { putExtra(EXTRA_APK_NAME, it) }
            apkUrl?.let { putExtra(EXTRA_APK_URL, it) }
            checksumsUrl?.let { putExtra(EXTRA_CHECKSUMS_URL, it) }
        }
        return PendingIntent.getBroadcast(
            mContext,
            2,
            downloadIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = mContext.getString(R.string.app_update_notification_channel_name)
            val descriptionText = mContext.getString(R.string.app_update_notification_channel_description)
            val importance = NotificationManager.IMPORTANCE_LOW
            val channel = NotificationChannel(NOTIFICATION_CHANNEL_ID, name, importance).apply {
                description = descriptionText
            }

            val notificationManager = mContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    fun cancelNotification(){
        val notificationManager = mContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancel(NOTIFICATION_ID)
    }

}