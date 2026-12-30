package ca.pkay.rcloneexplorer.notifications

import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.PendingIntent.FLAG_IMMUTABLE
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.R

class GenericSyncNotification(var mContext: Context) {

    fun updateGenericNotification(
        title: String,
        content: String,
        icon: Int,
        bigTextArray: ArrayList<String>,
        percent: Int,
        cls: Class<*>?,
        cancelIntent: PendingIntent?,
        channelID: String
    ): NotificationCompat.Builder {
        val bigText = StringBuilder()
        for (i in bigTextArray.indices) {
            bigText.append(bigTextArray[i])
            if (i < bigTextArray.lastIndex) {
                bigText.append("\n")
            }
        }
        val targetClass: Class<*> = if (cls != null && Activity::class.java.isAssignableFrom(cls)) {
            cls
        } else {
            MainActivity::class.java
        }
        val foregroundIntent = Intent(mContext, targetClass)
        val pendingIntent = PendingIntent.getActivity(mContext, 0, foregroundIntent, FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)


        val publicVersion = NotificationCompat.Builder(mContext, channelID)
            .setSmallIcon(icon)
            .setContentTitle(mContext.getString(R.string.app_name))
            .setContentText(mContext.getString(R.string.notification_private_content))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        val notificationBuilder = NotificationCompat.Builder(
            mContext,
            channelID
        )
            .setSmallIcon(icon)
            .setContentTitle(title)
            .setContentText(content)
            .setContentIntent(pendingIntent)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText.toString()))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent, false)

        if(cancelIntent != null) {
            notificationBuilder.addAction(
                R.drawable.ic_cancel_download,
                mContext.getString(R.string.cancel),
                cancelIntent
            )
        }
        return notificationBuilder


    }

    fun setNotificationChannel(channelID: String, channelName: String, description: String, groupID: String, groupDescription: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Create the NotificationChannel, but only on API 26+ because
            // the NotificationChannel class is new and not in the support library
            val channel = NotificationChannel(channelID, channelName, NotificationManager.IMPORTANCE_LOW)
            channel.description = description
            // Register the channel with the system
            val notificationManager = mContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannelGroup(NotificationChannelGroup(groupID, groupDescription))
            channel.group = groupID
            notificationManager.createNotificationChannel(channel)
        }
    }

    companion object {
        fun  getFlags(): Int {
            return FLAG_IMMUTABLE
        }
    }
}
