package ca.pkay.rcloneexplorer.workmanager

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Parcel
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.preference.PreferenceManager
import androidx.work.ForegroundInfo
import androidx.work.Worker
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Log2File
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.notifications.prototypes.WorkerNotification
import ca.pkay.rcloneexplorer.notifications.support.StatusObject
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.FavoritesRepository
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.SyncLog
import ca.pkay.rcloneexplorer.util.WifiConnectivitiyUtil
import de.felixnuesse.extract.extensions.tag
import de.felixnuesse.extract.notifications.implementations.DownloadWorkerNotification
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.InterruptedIOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import android.util.Log
import de.felixnuesse.extract.notifications.implementations.DeleteWorkerNotification
import de.felixnuesse.extract.notifications.implementations.MoveWorkerNotification
import de.felixnuesse.extract.notifications.implementations.UploadWorkerNotification


class EphemeralWorker (private var mContext: Context, workerParams: WorkerParameters): Worker(mContext, workerParams) {


    companion object {
        const val EPHEMERAL_TYPE = "TASK_EPHEMERAL_TYPE"
        const val REMOTE = "REMOTE"

        const val DOWNLOAD_TARGETPATH = "DOWNLOAD_TARGETPATH"
        const val DOWNLOAD_SOURCE = "DOWNLOAD_SOURCE"

        const val UPLOAD_FILE = "UPLOAD_FILE"
        const val UPLOAD_TARGETPATH = "UPLOAD_TARGETPATH"

        const val MOVE_FILE = "MOVE_FILE"
        const val MOVE_TARGETPATH = "MOVE_TARGETPATH"

        const val DELETE_FILE = "DELETE_FILE"
        private const val MIN_PROGRESS_NOTIFY_INTERVAL_MS = 750L
        private val completionNotificationSeq = AtomicInteger(200_000)
    }

    internal enum class FAILURE_REASON {
        NO_FAILURE, NO_UNMETERED, NO_CONNECTION, RCLONE_ERROR, CONNECTIVITY_CHANGED, CANCELLED, NO_TASK
    }

    // Objects
    private var mNotificationManager: WorkerNotification? = null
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
    @Volatile
    private var stagedUploadFile: String? = null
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
    private val ongoingNotificationID = Random.nextInt(1, Int.MAX_VALUE)


    @Volatile
    private var mTitle: String = mNotificationManager?.initialTitle ?: ""

    override fun doWork(): Result {
        if (inputData.getString(EPHEMERAL_TYPE) == Type.UPLOAD.name) {
            stagedUploadFile = inputData.getString(UPLOAD_FILE)
        }
        if (VaultManager.isLocked(mContext)) {
            log("Vault is locked; skipping ephemeral work")
            cleanupStagedShareFile()
            return Result.failure()
        }
        if (!inputData.keyValueMap.containsKey(EPHEMERAL_TYPE)) {
            log("Critical: No valid ephemeral type passed!")
            return Result.failure()
        }

        val typeString = inputData.getString(EPHEMERAL_TYPE).orEmpty()
        val type = try {
            Type.valueOf(typeString)
        } catch (e: IllegalArgumentException) {
            log("Critical: Unknown ephemeral type '$typeString'")
            return Result.failure()
        }

        if (sIsLoggingEnabled) {
            log2File = Log2File(mContext)
        }
        mNotificationManager = prepareNotificationManager(type)
        mTitle = mNotificationManager?.initialTitle ?: ""
        mNotificationManager?.setCancelId(id)

        registerBroadcastReceivers()
        return try {
            updateForegroundNotification(
                mNotificationManager?.updateNotification(
                    mTitle,
                    mTitle,
                    ArrayList(),
                    0,
                    ongoingNotificationID
                )
            )

            val remoteItem = getRemoteitemFromParcel(REMOTE)
            if (remoteItem == null) {
                log("$REMOTE: No valid remote was passed!")
                failureReason = FAILURE_REASON.NO_TASK
                postSync()
                return Result.failure()
            }

            if (preconditionsMet()) {
                if (isStopped || failureReason == FAILURE_REASON.CANCELLED) {
                    failureReason = FAILURE_REASON.CANCELLED
                    postSync()
                    return Result.failure()
                }
                // do not instantiate rclone when you dont want it to run.
                // It will immediately run!
                var affectedItem: FileItem? = null
                var moveTarget: String? = null
                var broadcastPath: String? = null
                val proc = when (type) {
                    Type.DOWNLOAD -> {
                        val target = inputData.getString(DOWNLOAD_TARGETPATH) ?: run {
                            failureReason = FAILURE_REASON.NO_TASK
                            postSync()
                            return Result.failure()
                        }
                        val fileItem = getFileitemFromParcel(DOWNLOAD_SOURCE) ?: run {
                            failureReason = FAILURE_REASON.NO_TASK
                            postSync()
                            return Result.failure()
                        }
                        Rclone(mContext).downloadFile(
                            remoteItem,
                            fileItem,
                            target
                        )
                    }
                    Type.UPLOAD -> {
                        val target = inputData.getString(UPLOAD_TARGETPATH) ?: run {
                            failureReason = FAILURE_REASON.NO_TASK
                            postSync()
                            return Result.failure()
                        }
                        val file = inputData.getString(UPLOAD_FILE) ?: run {
                            failureReason = FAILURE_REASON.NO_TASK
                            postSync()
                            return Result.failure()
                        }
                        broadcastPath = target
                        stagedUploadFile = file
                        Rclone(mContext).uploadFile(
                            remoteItem,
                            target,
                            file
                        )
                    }
                    Type.MOVE -> {
                        val target = inputData.getString(MOVE_TARGETPATH) ?: run {
                            failureReason = FAILURE_REASON.NO_TASK
                            postSync()
                            return Result.failure()
                        }
                        val fileItem = getFileitemFromParcel(MOVE_FILE) ?: run {
                            failureReason = FAILURE_REASON.NO_TASK
                            postSync()
                            return Result.failure()
                        }
                        affectedItem = fileItem
                        moveTarget = target
                        broadcastPath = target
                        Rclone(mContext).moveTo(
                            remoteItem,
                            fileItem,
                            target
                        )
                    }
                    Type.DELETE -> {
                        val fileItem = getFileitemFromParcel(DELETE_FILE) ?: run {
                            failureReason = FAILURE_REASON.NO_TASK
                            postSync()
                            return Result.failure()
                        }
                        affectedItem = fileItem
                        broadcastPath = ca.pkay.rcloneexplorer.util.RemoteFileActions.resolveParentPathForMove(remoteItem.name, fileItem.path)
                        Rclone(mContext).deleteItems(
                            remoteItem,
                            fileItem
                        )
                    }
                }
                sRcloneProcess = proc
                if (proc != null) {
                    VaultManager.registerWorkerProcess(proc)
                }
                if (isStopped || failureReason == FAILURE_REASON.CANCELLED) {
                    proc?.destroy()
                    failureReason = FAILURE_REASON.CANCELLED
                    postSync()
                    return Result.failure()
                }
                handleSync(mTitle)
                if (failureReason == FAILURE_REASON.NO_FAILURE) {
                    if (broadcastPath != null) {
                        sendUploadFinishedBroadcast(remoteItem.name, broadcastPath)
                    }
                    if (affectedItem != null && statusObject.mErrorList.isEmpty() && !VaultManager.isLocked(mContext)) {
                        when (type) {
                            Type.MOVE -> moveTarget?.let { target ->
                                FavoritesRepository.handleItemMoved(
                                    mContext,
                                    remoteItem.name,
                                    affectedItem.path,
                                    target,
                                    affectedItem.name,
                                    affectedItem.isDir
                                )
                            }
                            Type.DELETE -> FavoritesRepository.handleItemDeleted(
                                mContext,
                                remoteItem.name,
                                affectedItem.path,
                                affectedItem.isDir
                            )
                            else -> Unit
                        }
                    }
                }
            } else {
                log("Preconditions are not met!")
                postSync()
                return Result.failure()
            }

            postSync()
            if (failureReason == FAILURE_REASON.NO_FAILURE) Result.success() else Result.failure()
        } finally {
            sRcloneProcess?.let { VaultManager.unregisterWorkerProcess(it) }
            mNotificationManager?.cancelSyncNotification(ongoingNotificationID)
            unregisterConnectivityReceiver()
            cleanupStagedShareFile()
        }
    }

    private fun cleanupStagedShareFile() {
        val path = stagedUploadFile ?: return
        stagedUploadFile = null
        val stagingDir = java.io.File(mContext.cacheDir, "share_staging")
        val target = java.io.File(path)
        if (ca.pkay.rcloneexplorer.security.SecurityUtils.isPathInside(target, stagingDir)) {
            try {
                ca.pkay.rcloneexplorer.security.VaultCrypto.secureDelete(target)
                val parent = target.parentFile
                if (parent != null && parent != stagingDir &&
                    ca.pkay.rcloneexplorer.security.SecurityUtils.isPathInside(parent, stagingDir)
                ) {
                    parent.deleteRecursively()
                }
            } catch (_: Exception) {
            }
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
        mNotificationManager?.cancelSyncNotification(ongoingNotificationID)
        if (!VaultManager.isLocked(mContext)) {
            SyncLog.info(mContext, mTitle, mContext.getString(R.string.operation_sync_cancelled))
            SyncLog.info(mContext, mTitle, statusObject.toString())
        }
        finishWork()
    }

    private fun finishWork() {
        sRcloneProcess?.destroy()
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

    fun prepareNotificationManager(type: Type): WorkerNotification {
        return when(type){
            Type.DOWNLOAD -> DownloadWorkerNotification(mContext)
            Type.UPLOAD -> UploadWorkerNotification(mContext)
            Type.DELETE -> DeleteWorkerNotification(mContext)
            Type.MOVE -> MoveWorkerNotification(mContext)
        }
    }

    private fun handleSync(title: String) {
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
                                    updateForegroundNotification(mNotificationManager?.updateNotification(
                                        title,
                                        statusObject.notificationContent,
                                        statusObject.notificationBigText,
                                        pct,
                                        ongoingNotificationID
                                    ))
                                }
                            }
                        } catch (e: JSONException) {
                            ca.pkay.rcloneexplorer.util.FLog.e(
                                tag(),
                                "Error: malformed log line: %s",
                                ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(line)
                            )
                        }
                    }
                }
            } catch (e: InterruptedIOException) {
                FLog.e(tag(), "onHandleIntent: I/O interrupted, stream closed", e)
            } catch (e: IOException) {
                FLog.e(tag(), "onHandleIntent: error reading stderr", e)
            }
            try {
                val exitCode = localProcessReference.waitFor()
                if (exitCode == 0 && failureReason == FAILURE_REASON.NO_FAILURE) {
                    completedSuccessfully.set(true)
                } else if (exitCode != 0 && failureReason == FAILURE_REASON.NO_FAILURE) {
                    failureReason = FAILURE_REASON.RCLONE_ERROR
                }
            } catch (e: InterruptedException) {
                FLog.e(tag(), "onHandleIntent: error waiting for process", e)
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
        mNotificationManager?.cancelSyncNotification(ongoingNotificationID)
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
        val content = mContext.getString(R.string.operation_failed_cancelled)
        SyncLog.info(mContext, mTitle, content)
        mNotificationManager?.showCancelledNotification(
            mTitle,
            content,
            notificationId,
            0
        )
    }

    private fun showSuccessNotification(notificationId: Int) {
        //Todo: Show sync-errors in notification. Also see line 169
        //Todo: This should be context dependend on the type. It is currently not!


        val currentFile = getCurrentFile()
        var message = if (currentFile != null) {
            mNotificationManager?.generateSuccessMessage(statusObject, currentFile) ?: "error"
        } else {
            mTitle
        }

        mNotificationManager?.showSuccessNotification(
            mTitle,
            message,
            notificationId
        )

        message += """
                        
        Est. Speed: ${statusObject.getEstimatedAverageSpeed()}
        Avg. Speed: ${statusObject.getLastItemAverageSpeed()}
                        """.trimIndent()
        //SyncLog.info(mContext, mContext.getString(R.string.operation_success, mTitle), message)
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
        mNotificationManager?.showFailedNotification(
            mTitle,
            text,
            notificationId,
           0
        )
    }

    private fun preconditionsMet(): Boolean {
        val wifiOnly = mPreferences.getBoolean(mContext.getString(R.string.pref_key_wifi_only_transfers), false)
        val connection = WifiConnectivitiyUtil.dataConnection(this.applicationContext)
        if (wifiOnly && connection === WifiConnectivitiyUtil.Connection.METERED) {
            failureReason = FAILURE_REASON.NO_UNMETERED
            return false
        } else if (connection === WifiConnectivitiyUtil.Connection.DISCONNECTED || connection === WifiConnectivitiyUtil.Connection.NOT_AVAILABLE) {
            failureReason = FAILURE_REASON.NO_CONNECTION
            return false
        }

        return true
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
                    FLog.w(tag(), "Failed promoting EphemeralWorker to foreground; falling back to standard notification", e)
                }
            }
            ca.pkay.rcloneexplorer.util.NotificationUtils.createNotification(mContext, ongoingNotificationID, it)
        }
    }


    private fun log(message: String) {
        FLog.e(tag(), "EphemeralWorker: $message")
    }

    private fun getString(@StringRes resId: Int?): String {
        return if (resId == null) {
            "Error"
        } else {
            mContext.getString(resId)
        }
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
                val wifiOnly = mPreferences.getBoolean(getString(R.string.pref_key_wifi_only_transfers), false)
                if (!connected && wifiOnly) {
                    sConnectivityChanged = true
                    failureReason = FAILURE_REASON.CONNECTIVITY_CHANGED
                    sRcloneProcess?.destroy()
                }
            }
        }

    private fun getFileitemFromParcel(key: String): FileItem? {
        val sourceParcelByteArray = inputData.getByteArray(key)
        if (sourceParcelByteArray == null || sourceParcelByteArray.isEmpty()) {
            log("No valid FileItem passed for key=$key")
            return null
        }

        val parcel = Parcel.obtain()
        return try {
            parcel.unmarshall(sourceParcelByteArray, 0, sourceParcelByteArray.size)
            parcel.setDataPosition(0)
            FileItem.CREATOR.createFromParcel(parcel)
        } catch (e: Exception) {
            FLog.e(tag(), "Corrupt FileItem parcel for key=$key", e)
            null
        } finally {
            parcel.recycle()
        }
    }

    private fun getRemoteitemFromParcel(key: String): RemoteItem? {
        val sourceParcelByteArray = inputData.getByteArray(key)
        if (sourceParcelByteArray == null || sourceParcelByteArray.isEmpty()) {
            log("No valid target was passed!")
            return null
        }

        val parcel = Parcel.obtain()
        return try {
            parcel.unmarshall(sourceParcelByteArray, 0, sourceParcelByteArray.size)
            parcel.setDataPosition(0)
            RemoteItem.CREATOR.createFromParcel(parcel)
        } catch (e: Exception) {
            FLog.e(tag(), "Corrupt RemoteItem parcel for key=$key", e)
            null
        } finally {
            parcel.recycle()
        }
    }

    private fun getCurrentFile(): FileItem? {
        val rawType = inputData.getString(EPHEMERAL_TYPE) ?: Type.DOWNLOAD.name
        val type = try {
            Type.valueOf(rawType)
        } catch (_: IllegalArgumentException) {
            return null
        }
        return when (type) {
            Type.DOWNLOAD -> {
                getFileitemFromParcel(DOWNLOAD_SOURCE)
            }
            Type.UPLOAD -> {
                val pathAndName = inputData.getString(UPLOAD_FILE) ?: ""
                val slash = pathAndName.lastIndexOf('/')
                val name = if (slash >= 0) pathAndName.substring(slash + 1) else pathAndName
                val path = if (slash >= 0) pathAndName.substring(0, slash + 1) else ""
                // TODO: Make this work properly! All the params are guessed!
                FileItem(
                    RemoteItem("", ""),
                    path,
                    name,
                    0L,
                    "modTime",
                    "mimeType",
                    false,
                    false
                )
            }
            Type.MOVE -> {
                getFileitemFromParcel(MOVE_FILE)
            }
            Type.DELETE -> {
                getFileitemFromParcel(DELETE_FILE)
            }
        }
    }
}
