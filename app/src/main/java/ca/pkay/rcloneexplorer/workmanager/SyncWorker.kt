package ca.pkay.rcloneexplorer.workmanager

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
import android.net.wifi.WifiManager
import android.os.Build
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.preference.PreferenceManager
import androidx.work.ForegroundInfo
import androidx.work.Worker
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Log2File
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.notifications.GenericSyncNotification
import ca.pkay.rcloneexplorer.notifications.ReportNotifications
import ca.pkay.rcloneexplorer.notifications.SyncServiceNotifications
import ca.pkay.rcloneexplorer.notifications.SyncServiceNotifications.Companion.GROUP_ID
import ca.pkay.rcloneexplorer.notifications.support.StatusObject
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.SyncLog
import ca.pkay.rcloneexplorer.util.WifiConnectivitiyUtil
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.InterruptedIOException
import java.util.Random
import java.util.concurrent.atomic.AtomicInteger

class SyncWorker (private var mContext: Context, workerParams: WorkerParameters): Worker(mContext, workerParams) {

    companion object {
        const val TASK_ID = "TASK_ID"
        const val TASK_EPHEMERAL = "TASK_EPHEMERAL"
        private const val TAG = "SyncWorker"
        private const val MIN_PROGRESS_NOTIFY_INTERVAL_MS = 750L
        private val completionNotificationSeq = AtomicInteger(100_000)
        private val channelsInitialized = java.util.concurrent.atomic.AtomicBoolean(false)

        //those Extras do not follow the above schema, because they are exposed to external applications
        //That means shorter values make it easier to use. There is no other technical reason
        const val TASK_SYNC_ACTION = "START_TASK"
        const val TASK_CANCEL_ACTION = "CANCEL_TASK"
        const val EXTRA_TASK_ID = "task"

        // Todo: Allow SyncWorker to run in silent mode, or remove this!
        const val EXTRA_TASK_SILENT = "notification"
    }



    internal enum class FAILURE_REASON {
        NO_FAILURE, NO_UNMETERED, NO_CONNECTION, RCLONE_ERROR, CONNECTIVITY_CHANGED, CANCELLED, NO_TASK
    }

    // Objects
    private val mRclone by lazy { Rclone(mContext) }
    private var mNotificationManager = SyncServiceNotifications(mContext)
    private val mPreferences = PreferenceManager.getDefaultSharedPreferences(mContext)


    private var log2File: Log2File? = null



    // States
    private val sIsLoggingEnabled = mPreferences.getBoolean(getString(R.string.pref_key_logs), false)
    @Volatile
    private var sConnectivityChanged = false
    @Volatile
    private var receiverRegistered = false

    @Volatile
    private var sRcloneProcess: Process? = null
    private val statusObject = StatusObject(mContext)
    @Volatile
    private var failureReason = FAILURE_REASON.NO_FAILURE
    private val endNotificationAlreadyPosted = java.util.concurrent.atomic.AtomicBoolean(false)
    private val completedSuccessfully = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile
    private var foregroundPromoted = false
    @Volatile
    private var foregroundPromotionFailed = false
    private var silentRun = false
    private val ongoingNotificationID = Random().nextInt(Int.MAX_VALUE - 1) + 1


    // Task
    private lateinit var mTask: Task
    @Volatile
    private var mTitle: String = mContext.getString(R.string.sync_service_notification_startingsync)



    override fun doWork(): Result {
        if (VaultManager.isLocked(mContext)) {
            log("Vault is locked; skipping sync work")
            return Result.failure()
        }

        if (sIsLoggingEnabled) {
            log2File = Log2File(mContext)
        }
        mNotificationManager.setCancelId(id)
        prepareNotifications()
        registerBroadcastReceivers()

        updateForegroundNotification(mNotificationManager.updateSyncNotification(
            mTitle,
            mTitle,
            ArrayList(),
            0,
            ongoingNotificationID
        ))


        var ephemeralTask: Task? = null

        if (inputData.keyValueMap.containsKey(TASK_ID)) {
            val id = inputData.getLong(TASK_ID, -1)
            ephemeralTask = DatabaseHandler.getInstance(mContext).getTask(id)
        }

        if(inputData.keyValueMap.containsKey(TASK_EPHEMERAL)){
            val taskString = inputData.getString(TASK_EPHEMERAL) ?: ""
            if(taskString.isNotEmpty()) {
                try {
                    ephemeralTask = Task.fromString(taskString)
                } catch (e: Exception) {
                    log("Could not deserialize")
                }
            }
        }

        return try {
            if (ephemeralTask != null) {
                mTask = ephemeralTask
                handleTask()
                postSync()
                if (failureReason == FAILURE_REASON.NO_FAILURE) Result.success() else Result.failure()
            } else {
                failureReason = FAILURE_REASON.NO_TASK
                postSync()
                Result.failure()
            }
        } finally {
            mNotificationManager.cancelSyncNotification(ongoingNotificationID)
            unregisterConnectivityReceiver()
        }
    }

    override fun onStopped() {
        super.onStopped()
        if (completedSuccessfully.get()) {
            return
        }
        if (failureReason == FAILURE_REASON.NO_FAILURE) {
            failureReason = FAILURE_REASON.CANCELLED
        }
        sRcloneProcess?.let { proc ->
            proc.destroy()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try {
                    if (!proc.waitFor(300, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                        proc.destroyForcibly()
                    }
                } catch (_: InterruptedException) {
                    proc.destroyForcibly()
                    Thread.currentThread().interrupt()
                }
            }
        }
        mNotificationManager.cancelSyncNotification(ongoingNotificationID)
        if (!VaultManager.isLocked(mContext)) {
            SyncLog.info(mContext, mTitle, mContext.getString(R.string.operation_sync_cancelled))
            SyncLog.info(mContext, mTitle, statusObject.toString())
        }
        finishWork()
    }

    private fun finishWork() {
        sRcloneProcess?.let {
            VaultManager.unregisterWorkerProcess(it)
            it.destroy()
        }
        unregisterConnectivityReceiver()
        postSync()
    }

    @Synchronized
    private fun unregisterConnectivityReceiver() {
        if (!receiverRegistered) {
            return
        }
        try {
            mContext.unregisterReceiver(connectivityChangeBroadcastReceiver)
        } catch (e: IllegalArgumentException) {
            log("Connectivity receiver already unregistered")
        } finally {
            receiverRegistered = false
        }
    }

    private fun handleTask() {
        mTitle = mTask.title
        mNotificationManager.setCancelId(id)
        val remoteItem = mRclone.getRemoteItemFromName(mTask.remoteId)
        if (remoteItem == null) {
            failureReason = FAILURE_REASON.RCLONE_ERROR
            SyncLog.error(mContext, mTitle, mContext.getString(R.string.remote_not_found))
            return
        }

        if (mTask.title == "") {
            mTitle = mTask.remotePath
        }
        if (arePreconditionsMet()) {
            if (isStopped || failureReason == FAILURE_REASON.CANCELLED) {
                failureReason = FAILURE_REASON.CANCELLED
                return
            }
            val proc = mRclone.sync(
                remoteItem,
                mTask.localPath,
                mTask.remotePath,
                mTask.direction,
                mTask.md5sum
            )
            sRcloneProcess = proc
            if (proc != null) {
                VaultManager.registerWorkerProcess(proc)
            }
            if (isStopped || failureReason == FAILURE_REASON.CANCELLED) {
                proc?.destroy()
                failureReason = FAILURE_REASON.CANCELLED
                return
            }
            handleSync(mTitle)
            if (failureReason == FAILURE_REASON.NO_FAILURE) {
                sendUploadFinishedBroadcast(remoteItem.name, mTask.remotePath)
            }
        }
    }

    private fun handleSync(title: String) {
        SyncLog.info(mContext, mTitle, mContext.getString(R.string.operation_start_sync))
        if (sRcloneProcess != null) {
            val localProcessReference = sRcloneProcess!!
            val stdoutDrainer = Thread {
                try {
                    BufferedReader(InputStreamReader(localProcessReference.inputStream)).use { out ->
                        while (out.readLine() != null) {
                        }
                    }
                } catch (_: IOException) {
                }
            }.apply {
                isDaemon = true
                start()
            }
            var lastNotifyMs = 0L
            var lastNotifiedPercent = -1
            try {
                BufferedReader(InputStreamReader(localProcessReference.errorStream)).use { reader ->
                    val iterator = reader.lineSequence().iterator()
                    while (iterator.hasNext()) {
                        val line = iterator.next()
                        try {
                            val logline = JSONObject(line)
                            val level = logline.optString("level")
                            val hasStats = logline.has("stats")
                            if (level == "error" || level == "critical") {
                                if (sIsLoggingEnabled && !VaultManager.isLocked(mContext)) {
                                    log2File?.log(line)
                                }
                                statusObject.parseLoglineToStatusObject(logline)
                            } else if (hasStats) {
                                statusObject.parseLoglineToStatusObject(logline)
                            }

                            if (hasStats) {
                                val now = android.os.SystemClock.elapsedRealtime()
                                val pct = statusObject.notificationPercent
                                if (now - lastNotifyMs >= MIN_PROGRESS_NOTIFY_INTERVAL_MS || (pct == 100 && lastNotifiedPercent != 100)) {
                                    lastNotifyMs = now
                                    lastNotifiedPercent = pct
                                    updateForegroundNotification(mNotificationManager.updateSyncNotification(
                                        title,
                                        statusObject.notificationContent,
                                        statusObject.notificationBigText,
                                        pct,
                                        ongoingNotificationID
                                    ))
                                }
                            }
                        } catch (e: JSONException) {
                            FLog.e(
                                TAG,
                                "SyncService-Error: malformed log line: %s",
                                ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(line)
                            )
                        }
                    }
                }
            } catch (e: InterruptedIOException) {
                FLog.e(TAG, "onHandleIntent: I/O interrupted, stream closed", e)
            } catch (e: IOException) {
                FLog.e(TAG, "onHandleIntent: error reading stderr", e)
            }
            try {
                val exitCode = localProcessReference.waitFor()
                if (exitCode == 0 && failureReason == FAILURE_REASON.NO_FAILURE) {
                    completedSuccessfully.set(true)
                } else if (exitCode != 0 && failureReason == FAILURE_REASON.NO_FAILURE) {
                    failureReason = FAILURE_REASON.RCLONE_ERROR
                }
            } catch (e: InterruptedException) {
                FLog.e(TAG, "onHandleIntent: error waiting for process", e)
                if (failureReason == FAILURE_REASON.NO_FAILURE) {
                    failureReason = FAILURE_REASON.CANCELLED
                }
            } finally {
                try {
                    stdoutDrainer.join(500)
                } catch (_: InterruptedException) {
                }
            }
        } else {
            log("Sync: No Rclone Process!")
            if (failureReason == FAILURE_REASON.NO_FAILURE) {
                failureReason = FAILURE_REASON.RCLONE_ERROR
            }
        }
        mNotificationManager.cancelSyncNotification(ongoingNotificationID)
    }

    private fun postSync() {
        if (!endNotificationAlreadyPosted.compareAndSet(false, true)) {
            return
        }
        if (silentRun) {
            return
        }

        val notificationId = completionNotificationSeq.getAndIncrement()

        var content = mContext.getString(R.string.operation_failed_unknown, mTitle)
        when (failureReason) {
            FAILURE_REASON.NO_FAILURE -> {
                showSuccessNotification(notificationId)
                return
            }
            FAILURE_REASON.CANCELLED -> {
                showCancelledNotification(notificationId)
                return
            }
            FAILURE_REASON.NO_TASK -> {
                content = getString(R.string.operation_failed_notask)
            }
            FAILURE_REASON.CONNECTIVITY_CHANGED -> {
                content = mContext.getString(R.string.operation_failed_data_change, mTitle)
            }
            FAILURE_REASON.NO_UNMETERED -> {
                content = mContext.getString(R.string.operation_failed_no_unmetered, mTitle)
            }
            FAILURE_REASON.NO_CONNECTION -> {
                content = mContext.getString(R.string.operation_failed_no_connection, mTitle)
            }
            FAILURE_REASON.RCLONE_ERROR -> {
                content = mContext.getString(R.string.operation_failed_unknown_rclone_error, mTitle)
            }
        }
        showFailNotification(notificationId, content)
        finishWork()
    }

    private fun showCancelledNotification(notificationId: Int) {
        SyncLog.info(mContext, mTitle, mContext.getString(R.string.operation_failed_cancelled))
        val taskId = if (::mTask.isInitialized) mTask.id else -1L
        mNotificationManager.showCancelledNotificationOrReport(
            mTitle,
            notificationId,
            taskId
        )
    }

    private fun showSuccessNotification(notificationId: Int) {
        //Todo: Show sync-errors in notification. Also see line 169

        var message = generateSuccessMessage(statusObject)
        mNotificationManager.showSuccessNotificationOrReport(
            mTitle,
            message,
            notificationId
        )

        message += """
                        
        Est. Speed: ${statusObject.getEstimatedAverageSpeed()}
        Avg. Speed: ${statusObject.getLastItemAverageSpeed()}
                        """.trimIndent()
        SyncLog.info(mContext, mContext.getString(R.string.operation_success, mTitle), message)
    }

    // this is currently only a useless mapper. It is supposed to keep this worker in sync with the ephemeral one.
    // when they are merged eventually, this can be easily extracted.
    private fun generateSuccessMessage(statusObject: StatusObject): String {
        var message = mContext.resources.getQuantityString(
                R.plurals.operation_success_description,
                statusObject.getTotalTransfers(),
                mTitle,
                statusObject.getTotalSize(),
                statusObject.getTotalTransfers()
        )
        if (statusObject.getTotalTransfers() == 0) {
            message = mContext.resources.getString(R.string.operation_success_description_zero)
        }
        if (statusObject.getDeletions() > 0) {
            message += """
                        
                        ${
                mContext.getString(
                        R.string.operation_success_description_deletions_prefix,
                        statusObject.getDeletions()
                )
            }
                        """.trimIndent()
        }
        return message
    }

    private fun showFailNotification(notificationId: Int, content: String, wasCancelled: Boolean = false) {
        var text = content
        //Todo: check if we should also add errors on success
        statusObject.printErrors()
        val errors = statusObject.getAllErrorMessages()
        if (errors.isNotEmpty()) {
            text += """
                        
                        
                        
                        ${statusObject.getAllErrorMessages()}
                        """.trimIndent()
        }

        var notifyTitle = mContext.getString(R.string.operation_failed)
        if (wasCancelled) {
            notifyTitle = mContext.getString(R.string.operation_failed_cancelled)
        }
        SyncLog.error(mContext, notifyTitle, "$mTitle: $text")
        val taskId = if (::mTask.isInitialized) mTask.id else -1L
        mNotificationManager.showFailedNotificationOrReport(
            mTitle,
            text,
            notificationId,
            taskId
        )
    }

    private fun arePreconditionsMet(): Boolean {
        val connection = WifiConnectivitiyUtil.dataConnection(this.applicationContext)
        if (mTask.wifionly && connection === WifiConnectivitiyUtil.Connection.METERED) {
            failureReason = FAILURE_REASON.NO_UNMETERED
            return false
        } else if (connection === WifiConnectivitiyUtil.Connection.DISCONNECTED || connection === WifiConnectivitiyUtil.Connection.NOT_AVAILABLE) {
            failureReason = FAILURE_REASON.NO_CONNECTION
            return false
        }

        return true
    }

    private fun prepareNotifications() {
        if (!channelsInitialized.compareAndSet(false, true)) {
            return
        }
        val helper = GenericSyncNotification(mContext)
        helper.setNotificationChannel(
                SyncServiceNotifications.CHANNEL_ID,
                getString(R.string.sync_service_notification_channel_title),
                getString(R.string.sync_service_notification_channel_description),
                GROUP_ID,
                getString(R.string.sync_service_notification_group)
        )
        helper.setNotificationChannel(
            SyncServiceNotifications.CHANNEL_SUCCESS_ID,
            getString(R.string.sync_service_notification_channel_success_title),
            getString(R.string.sync_service_notification_channel_success_description),
                GROUP_ID,
                getString(R.string.sync_service_notification_group)
        )
        helper.setNotificationChannel(
            SyncServiceNotifications.CHANNEL_FAIL_ID,
            getString(R.string.sync_service_notification_channel_fail_title),
            getString(R.string.sync_service_notification_channel_fail_description),
                GROUP_ID,
                getString(R.string.sync_service_notification_group)
        )
        helper.setNotificationChannel(
            ReportNotifications.CHANNEL_REPORT_ID,
            getString(R.string.sync_service_notification_channel_report_title),
            getString(R.string.sync_service_notification_channel_report_description),
                GROUP_ID,
                getString(R.string.sync_service_notification_group)
        )
    }

    private fun sendUploadFinishedBroadcast(remote: String, path: String?) {
        val intent = Intent()
        intent.action = getString(R.string.background_service_broadcast)
        intent.putExtra(getString(R.string.background_service_broadcast_data_remote), remote)
        intent.putExtra(getString(R.string.background_service_broadcast_data_path), path)
        LocalBroadcastManager.getInstance(mContext).sendBroadcast(intent)
    }

    // Creates an instance of ForegroundInfo which can be used to update the
    // ongoing notification.
    private fun updateForegroundNotification(notification: Notification?) {
        notification?.let {
            if (!foregroundPromoted && !foregroundPromotionFailed) {
                val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ForegroundInfo(ongoingNotificationID, it, FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                } else {
                    ForegroundInfo(ongoingNotificationID, it)
                }
                try {
                    setForegroundAsync(info).get()
                    foregroundPromoted = true
                    return
                } catch (e: Exception) {
                    foregroundPromotionFailed = true
                    FLog.w(TAG, "Failed promoting SyncWorker to foreground; falling back to standard notification", e)
                }
            }
            ca.pkay.rcloneexplorer.util.NotificationUtils.createNotification(mContext, ongoingNotificationID, it)
        }
    }


    private fun log(message: String) {
        FLog.e(TAG, "SyncWorker: $message")
    }

    private fun getString(@StringRes resId: Int): String {
        return mContext.getString(resId)
    }

    @Synchronized
    private fun registerBroadcastReceivers() {
        if (receiverRegistered) {
            return
        }
        val intentFilter = IntentFilter()
        intentFilter.addAction(WifiManager.SUPPLICANT_CONNECTION_CHANGE_ACTION)
        ContextCompat.registerReceiver(
            mContext,
            connectivityChangeBroadcastReceiver,
            intentFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
    }

    private val connectivityChangeBroadcastReceiver: BroadcastReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (endNotificationAlreadyPosted.get()) {
                    return
                }
                val connected = intent.getBooleanExtra(WifiManager.EXTRA_SUPPLICANT_CONNECTED, true)
                val wifiOnly = (::mTask.isInitialized && mTask.wifionly)
                if (!connected && wifiOnly) {
                    sConnectivityChanged = true
                    failureReason = FAILURE_REASON.CONNECTIVITY_CHANGED
                    sRcloneProcess?.destroy()
                }
            }
        }

}
