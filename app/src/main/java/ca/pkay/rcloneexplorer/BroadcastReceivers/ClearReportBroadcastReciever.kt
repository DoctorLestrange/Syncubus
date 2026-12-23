package ca.pkay.rcloneexplorer.BroadcastReceivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.datastore.preferences.core.edit
import ca.pkay.rcloneexplorer.notifications.ReportNotifications
import ca.pkay.rcloneexplorer.notifications.dataStore
import kotlinx.coroutines.runBlocking


class ClearReportBroadcastReciever: BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null) return
        val action = intent?.action ?: return
        val (prefKey, countKey) = when (action) {
            ReportNotifications.REPORT_SUCCESS_DELETE_INTENT ->
                ReportNotifications.NOTIFICATION_CACHE_SUCCESS_PREFERENCE to ReportNotifications.NOTIFICATION_COUNT_SUCCESS_PREFERENCE
            ReportNotifications.REPORT_FAIL_DELETE_INTENT ->
                ReportNotifications.NOTIFICATION_CACHE_FAIL_PREFERENCE to ReportNotifications.NOTIFICATION_COUNT_FAIL_PREFERENCE
            else -> return
        }
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        Thread {
            try {
                synchronized(ReportNotifications.reportLock) {
                    runBlocking {
                        appContext.dataStore.edit { settings ->
                            settings[prefKey] = ""
                            settings[countKey] = 0
                        }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }.start()
    }
}