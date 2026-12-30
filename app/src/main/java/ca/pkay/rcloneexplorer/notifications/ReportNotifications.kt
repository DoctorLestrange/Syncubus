package ca.pkay.rcloneexplorer.notifications

import android.app.PendingIntent
import android.app.PendingIntent.FLAG_IMMUTABLE
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import ca.pkay.rcloneexplorer.BroadcastReceivers.ClearReportBroadcastReciever
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.NotificationUtils
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "notifications")

class ReportNotifications(var mContext: Context) {

    companion object {
        const val CHANNEL_REPORT_ID = "ca.pkay.rcexplorer.sync_report"

        private const val NOTIFICATION_ID_SUCESS_REPORT = 90
        private const val NOTIFICATION_ID_FAIL_REPORT = 91

        const val REPORT_SUCCESS_DELETE_INTENT = "REPORT_SUCCESS_DELETE_INTENT"
        const val REPORT_FAIL_DELETE_INTENT = "REPORT_FAIL_DELETE_INTENT"

        val NOTIFICATION_CACHE_SUCCESS_PREFERENCE = stringPreferencesKey("NOTIFICATION_CACHE_SUCCESS")
        val NOTIFICATION_CACHE_FAIL_PREFERENCE = stringPreferencesKey("NOTIFICATION_CACHE_FAIL")
        val NOTIFICATION_LAST_SUCCESS_ID_PREFERENCE = intPreferencesKey("NOTIFICATION_LAST_SUCCESS_ID")
        val NOTIFICATION_LAST_FAIL_ID_PREFERENCE = intPreferencesKey("NOTIFICATION_LAST_FAIL_ID")
        val NOTIFICATION_COUNT_SUCCESS_PREFERENCE = intPreferencesKey("NOTIFICATION_COUNT_SUCCESS")
        val NOTIFICATION_COUNT_FAIL_PREFERENCE = intPreferencesKey("NOTIFICATION_COUNT_FAIL")
        private const val MAX_REPORT_LINES = 20
        private const val MAX_REPORT_CHARS = 4096
        internal val reportLock = Any()

        @JvmStatic
        fun clearAll(context: Context) {
            val appCtx = context.applicationContext
            synchronized(reportLock) {
                val manager = NotificationManagerCompat.from(appCtx)
                try {
                    val prefs = runBlocking { appCtx.dataStore.data.first() }
                    prefs[NOTIFICATION_LAST_SUCCESS_ID_PREFERENCE]?.let { manager.cancel(it) }
                    prefs[NOTIFICATION_LAST_FAIL_ID_PREFERENCE]?.let { manager.cancel(it) }
                    manager.cancel(NOTIFICATION_ID_SUCESS_REPORT)
                    manager.cancel(NOTIFICATION_ID_FAIL_REPORT)
                    // Cancel grouped notification summaries (WorkerNotification / SyncServiceNotifications).
                    for (summaryId in intArrayOf(125, 144, 191, 390)) {
                        manager.cancel(summaryId)
                    }
                } catch (_: Exception) {
                }
                try {
                    runBlocking {
                        appCtx.dataStore.edit { it.clear() }
                    }
                } catch (_: Exception) {
                }
            }
        }

        internal fun buildPublicSummary(
            context: Context,
            titleRes: Int,
            iconRes: Int = R.drawable.ic_twotone_cloud_done_24
        ): android.app.Notification {
            return NotificationCompat.Builder(context, CHANNEL_REPORT_ID)
                .setSmallIcon(iconRes)
                .setContentTitle(context.getString(titleRes))
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
        }
    }

    private fun prependBounded(entry: String, existing: String): String {
        val combinedLines = (entry + existing).lineSequence()
            .filter { it.isNotBlank() }
            .take(MAX_REPORT_LINES)
            .joinToString("\n")
        return if (combinedLines.length > MAX_REPORT_CHARS) {
            combinedLines.substring(0, MAX_REPORT_CHARS)
        } else {
            combinedLines
        }
    }

    fun lastSuccededNotification(id: Int) {
        runBlocking {
            mContext.dataStore.edit { settings ->
                settings[NOTIFICATION_LAST_SUCCESS_ID_PREFERENCE] = id
            }
        }
    }

    fun cancelLastSuccededNotification() {
        val prefMap = runBlocking { mContext.dataStore.data.first() }
        val notificationManager = NotificationManagerCompat.from(mContext)
        notificationManager.cancel(prefMap[NOTIFICATION_LAST_SUCCESS_ID_PREFERENCE] ?: 0)
    }

    fun addToSuccessReport(title: String, line: String): Pair<String, Int> = synchronized(reportLock) {
        val content = "$title: $line\n"
        var updated = content.trimEnd()
        var count = 1
        runBlocking {
            mContext.dataStore.edit { settings ->
                val current = settings[NOTIFICATION_CACHE_SUCCESS_PREFERENCE] ?: ""
                updated = prependBounded(content, current)
                count = (settings[NOTIFICATION_COUNT_SUCCESS_PREFERENCE] ?: 0) + 1
                settings[NOTIFICATION_CACHE_SUCCESS_PREFERENCE] = updated
                settings[NOTIFICATION_COUNT_SUCCESS_PREFERENCE] = count
            }
        }
        Pair(updated, count)
    }

    fun recordSuccessAndNotify(
        title: String,
        line: String,
        notificationId: Int,
        showSingle: () -> Unit
    ) = synchronized(reportLock) {
        val prefMap = runBlocking { mContext.dataStore.data.first() }
        val existingCount = prefMap[NOTIFICATION_COUNT_SUCCESS_PREFERENCE]
            ?: (prefMap[NOTIFICATION_CACHE_SUCCESS_PREFERENCE] ?: "").lines().count { it.isNotBlank() }
        if (existingCount == 0) {
            showSingle()
            lastSuccededNotification(notificationId)
            addToSuccessReport(title, line)
        } else {
            cancelLastSuccededNotification()
            showSuccessReport(title, line)
        }
    }

    fun recordFailureAndNotify(
        title: String,
        line: String,
        notificationId: Int,
        showSingle: () -> Unit
    ) = synchronized(reportLock) {
        val prefMap = runBlocking { mContext.dataStore.data.first() }
        val existingCount = prefMap[NOTIFICATION_COUNT_FAIL_PREFERENCE]
            ?: (prefMap[NOTIFICATION_CACHE_FAIL_PREFERENCE] ?: "").lines().count { it.isNotBlank() }
        if (existingCount == 0) {
            showSingle()
            lastFailedNotification(notificationId)
            addToFailureReport(title, line)
        } else {
            cancelLastFailedNotification()
            showFailReport(title, line)
        }
    }

    fun showSuccessReport(title: String, line: String) {
        val (notificationContent, count) = addToSuccessReport(title, line)

        val builder = NotificationCompat.Builder(mContext, CHANNEL_REPORT_ID)
            .setSmallIcon(R.drawable.ic_twotone_cloud_done_24)
            .setContentTitle(mContext.getString(R.string.operation_report_success_title))
            .setContentText(mContext.getString(R.string.operation_report_success_short_content, count))
            .setStyle(NotificationCompat.BigTextStyle().bigText(notificationContent.trimEnd()))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(buildPublicSummary(mContext, R.string.operation_report_success_title))
            .setDeleteIntent(createDeleteIntent(REPORT_SUCCESS_DELETE_INTENT))

        val notificationManager = NotificationManagerCompat.from(mContext)
        notificationManager.cancel(NOTIFICATION_ID_SUCESS_REPORT)
        NotificationUtils.createNotification(mContext, NOTIFICATION_ID_SUCESS_REPORT, builder.build())
    }

    fun lastFailedNotification(id: Int) {
        runBlocking {
            mContext.dataStore.edit { settings ->
                settings[NOTIFICATION_LAST_FAIL_ID_PREFERENCE] = id
            }
        }
    }

    fun cancelLastFailedNotification() {
        val prefMap = runBlocking { mContext.dataStore.data.first() }
        val notificationManager = NotificationManagerCompat.from(mContext)
        notificationManager.cancel(prefMap[NOTIFICATION_LAST_FAIL_ID_PREFERENCE] ?: 0)
    }

    fun addToFailureReport(title: String, line: String): Pair<String, Int> = synchronized(reportLock) {
        val content = "$title: $line\n"
        var updated = content.trimEnd()
        var count = 1
        runBlocking {
            mContext.dataStore.edit { settings ->
                val current = settings[NOTIFICATION_CACHE_FAIL_PREFERENCE] ?: ""
                updated = prependBounded(content, current)
                count = (settings[NOTIFICATION_COUNT_FAIL_PREFERENCE] ?: 0) + 1
                settings[NOTIFICATION_CACHE_FAIL_PREFERENCE] = updated
                settings[NOTIFICATION_COUNT_FAIL_PREFERENCE] = count
            }
        }
        Pair(updated, count)
    }

    fun showFailReport(title: String, line: String) {
        val (notificationContent, count) = addToFailureReport(title, line)

        val builder = NotificationCompat.Builder(mContext, CHANNEL_REPORT_ID)
            .setSmallIcon(R.drawable.ic_twotone_cloud_error_24)
            .setContentTitle(mContext.getString(R.string.operation_report_fail_title))
            .setContentText(mContext.getString(R.string.operation_report_fail_short_content, count))
            .setStyle(NotificationCompat.BigTextStyle().bigText(notificationContent.trimEnd()))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                buildPublicSummary(
                    mContext,
                    R.string.operation_report_fail_title,
                    R.drawable.ic_twotone_cloud_error_24
                )
            )
            .setDeleteIntent(createDeleteIntent(REPORT_FAIL_DELETE_INTENT))

        val notificationManager = NotificationManagerCompat.from(mContext)
        notificationManager.cancel(NOTIFICATION_ID_FAIL_REPORT)
        NotificationUtils.createNotification(mContext, NOTIFICATION_ID_FAIL_REPORT, builder.build())
    }

    private fun createDeleteIntent(action: String): PendingIntent? {
        val intent = Intent(mContext, ClearReportBroadcastReciever::class.java)
        intent.action = action
        return PendingIntent.getBroadcast(
            mContext,
            action.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or FLAG_IMMUTABLE
        )
    }

    fun getFailures(): Int = synchronized(reportLock) {
        val prefMap = runBlocking { mContext.dataStore.data.first() }
        prefMap[NOTIFICATION_COUNT_FAIL_PREFERENCE]
            ?: (prefMap[NOTIFICATION_CACHE_FAIL_PREFERENCE] ?: "").lines().count { it.isNotBlank() }
    }

    fun getSucesses(): Int = synchronized(reportLock) {
        val prefMap = runBlocking { mContext.dataStore.data.first() }
        prefMap[NOTIFICATION_COUNT_SUCCESS_PREFERENCE]
            ?: (prefMap[NOTIFICATION_CACHE_SUCCESS_PREFERENCE] ?: "").lines().count { it.isNotBlank() }
    }
}
