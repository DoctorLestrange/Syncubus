package ca.pkay.rcloneexplorer.Services

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.SparseArray
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.FlagsUtil
import ca.pkay.rcloneexplorer.util.NotificationUtils
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class RcdService : Service(), RcloneRcd.JobsUpdateHandler {

    @Volatile
    private var rcloneRcd: RcloneRcd? = null

    @Volatile
    var isShutdown: Boolean = false
        private set

    private val availableLock = Object()

    @Volatile
    private var available: Boolean = false
    @Volatile
    private var initNanosTimestamp: Long = 0L
    @Volatile
    private var lastReportedRunning: Long = -1L
    @Volatile
    private var lastReportedFinished: Long = -1L
    @Volatile
    private var lastReportedFailed: Long = -1L

    private val binder: IBinder = RcdBinder()
    private lateinit var notificationManager: NotificationManagerCompat

    override fun onBind(intent: Intent?): IBinder {
        initNanosTimestamp = System.nanoTime()
        FLog.d(TAG, "onBind: client binds to service")
        return binder
    }

    override fun onRcdJobsUpdate(status: SparseArray<RcloneRcd.JobStatusResponse>) {
        if (isShutdown || rcloneRcd == null || VaultManager.isLocked(applicationContext)) {
            return
        }
        onNotifyUse()
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val foregroundIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(this, 0, foregroundIntent, flags)

        var running = 0L
        var finished = 0L
        var failed = 0L
        for (i in 0 until status.size()) {
            val response = status.valueAt(i)
            if (response.finished) {
                if (response.success) {
                    finished++
                } else {
                    FLog.w(TAG, "Job (id=%d): %s", response.id, response.error)
                    failed++
                }
            } else {
                running++
            }
        }

        if (running == lastReportedRunning &&
            finished == lastReportedFinished &&
            failed == lastReportedFailed
        ) {
            return
        }
        lastReportedRunning = running
        lastReportedFinished = finished
        lastReportedFailed = failed

        val statusLine = getString(R.string.rcd_service_notification_stats_template, running, finished, failed)

        val publicVersion = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_rclone_logo)
            .setContentTitle(getString(R.string.rcd_service_notification_running_in_background))
            .setContentText(getString(R.string.notification_private_content))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_rclone_logo)
            .setContentTitle(getString(R.string.rcd_service_notification_running_in_background))
            .setContentText(statusLine)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(pendingIntent)
            .addAction(
                R.drawable.ic_cancel_download,
                getString(R.string.rcd_service_notification_btn_stop_all),
                stopServiceIntent()
            )

        if (running > 0) {
            builder.setOngoing(true).setProgress(100, 25, true)
        }

        NotificationUtils.createNotification(this, PERSISTENT_NOTIFICATION_ID, builder.build())
    }

    fun manageJob(): RcloneRcd.JobStatusHandler = RcloneRcd.JobStatusHandler { }

    inner class RcdBinder : Binder() {
        val service: RcdService
            get() {
                FLog.d(TAG, "getService: returning RcdService")
                return this@RcdService
            }
    }

    override fun onRebind(intent: Intent?) {
        initNanosTimestamp = System.nanoTime()
        FLog.v(TAG, "onRebind: client binds again")
        super.onRebind(intent)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        FLog.v(TAG, "onUnbind: unbinding from client")
        return true
    }

    override fun onCreate() {
        super.onCreate()
        initNanosTimestamp = System.nanoTime()
        FLog.d(TAG, "onCreate: service is being created")
        isShutdown = false
        activeInstanceRef.set(this)
        notificationManager = NotificationManagerCompat.from(applicationContext)
        setNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        FLog.d(TAG, "onStartCommand: service onStart()")
        if (intent == null || VaultManager.isLocked(applicationContext)) {
            try {
                // Satisfy startForegroundService() contract before stopping self.
                showNotification()
            } catch (e: IllegalStateException) {
                FLog.w(TAG, "Could not promote RcdService before immediate stop", e)
            }
            shutdown()
            @Suppress("DEPRECATION")
            stopForeground(true)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (intent.action == ACTION_STOP_FOREGROUND) {
            FLog.d(TAG, "Removing foreground service")
            shutdown()
            @Suppress("DEPRECATION")
            stopForeground(true)
            stopSelf(startId)
        } else {
            synchronized(availableLock) {
                isShutdown = false
            }
            showNotification()
        }
        return START_NOT_STICKY
    }

    private fun showNotification() {
        val foregroundIntent = Intent(this, MainActivity::class.java).apply {
            action = ACTION_START_FOREGROUND
        }
        val pendingIntent = PendingIntent.getActivity(this, 0, foregroundIntent, FlagsUtil.getFlagImmutable())

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_rclone_logo)
            .setContentTitle(getString(R.string.rcd_service_notification_running_in_background))
            .setContentText(getString(R.string.rcd_service_notification_no_active_jobs))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .addAction(
                R.drawable.ic_cancel_download,
                getString(R.string.rcd_service_notification_btn_stop_all),
                stopServiceIntent()
            )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(PERSISTENT_NOTIFICATION_ID, builder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(PERSISTENT_NOTIFICATION_ID, builder.build())
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        shutdown()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        FLog.v(TAG, "onTaskRemoved(%s)", rootIntent.toString())
        super.onTaskRemoved(rootIntent)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        FLog.v(TAG, "onConfigurationChanged(%s)", newConfig.toString())
        super.onConfigurationChanged(newConfig)
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        if (isShutdown) {
            return
        }
        if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE) {
            val currentNanos = System.nanoTime()
            val graceNanos = initNanosTimestamp + TimeUnit.SECONDS.toNanos(ALIVE_SECONDS_CRITICAL.toLong())
            if (currentNanos > graceNanos) {
                val actualSeconds = TimeUnit.NANOSECONDS.toSeconds(currentNanos - graceNanos)
                FLog.v(TAG, "Unprotected (%ds) memory critical (level=%d), shutdown requested", actualSeconds, level)
                shutdownIfPossible()
            } else {
                FLog.v(TAG, "Protected memory critical (level=%d), ignoring signal", level)
            }
        } else if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            val currentNanos = System.nanoTime()
            val graceNanos = initNanosTimestamp + TimeUnit.SECONDS.toNanos(ALIVE_SECONDS_LOW.toLong())
            if (currentNanos > graceNanos) {
                FLog.v(TAG, "Unprotected memory low (level=%d), shutdown requested", level)
                shutdownIfPossible()
            } else {
                FLog.v(TAG, "Protected memory low (level=%d), ignoring signal", level)
            }
        } else if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) {
            FLog.v(TAG, "Memory moderate (level=%d), ignoring signal", level)
        }
    }

    fun onNotifyUse() {
        initNanosTimestamp = System.nanoTime()
    }

    private fun shutdownIfPossible() {
        val rcd = rcloneRcd ?: return
        if (!rcd.hasPendingJobs()) {
            FLog.d(TAG, "No running jobs, killing service")
            shutdown()
            @Suppress("DEPRECATION")
            stopForeground(true)
            stopSelf()
        }
    }

    private fun shutdown() {
        FLog.d(TAG, "Service shutting down")
        activeInstanceRef.compareAndSet(this, null)
        synchronized(availableLock) {
            rcloneRcd?.stopRcd()
            rcloneRcd = null
            available = false
            isShutdown = true
            availableLock.notifyAll()
        }
    }

    private fun stopServiceIntent(): PendingIntent {
        val cancelIntent = Intent(this, RcdServiceAction::class.java).apply {
            action = RcdServiceAction.ACTION_STOP_ALL
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        return PendingIntent.getBroadcast(this, 0, cancelIntent, flags)
    }

    fun waitOnline(timeout: Long): Boolean {
        val deadlineNs = System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(timeout.coerceAtLeast(0L))
        while (System.nanoTime() < deadlineNs) {
            val rcd = synchronized(availableLock) {
                if (isShutdown) return false
                rcloneRcd
            }
            if (rcd == null) {
                FLog.v(TAG, "rcd not yet online")
                synchronized(availableLock) {
                    if (isShutdown) return false
                    try {
                        val remainMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).coerceIn(1L, 150L)
                        availableLock.wait(remainMs)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return false
                    }
                }
                continue
            }
            try {
                // Never hold availableLock across a blocking HTTP call so shutdown() won't ANR.
                if (!rcd.isAlive) {
                    FLog.w(TAG, "waitOnline: rcd process exited early")
                    return false
                }
                val remainMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).coerceIn(100L, 1000L)
                rcd.isOnline(remainMs)
                synchronized(availableLock) {
                    if (rcloneRcd === rcd && !isShutdown) {
                        available = true
                        return true
                    }
                    return false
                }
            } catch (e: RcloneRcd.RcdOpException) {
                if (e.code == 401 || e.code == 403) {
                    FLog.e(TAG, "waitOnline: rcd rejected auth (HTTP %d)", e.code)
                    return false
                }
                FLog.v(TAG, "rcd not yet online (HTTP %d)", e.code)
                synchronized(availableLock) {
                    if (isShutdown) return false
                    try {
                        val remainMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).coerceIn(1L, 150L)
                        availableLock.wait(remainMs)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return false
                    }
                }
            } catch (_: IllegalArgumentException) {
                FLog.v(TAG, "rcd port not ready yet")
                synchronized(availableLock) {
                    if (isShutdown) return false
                    try {
                        val remainMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).coerceIn(1L, 150L)
                        availableLock.wait(remainMs)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return false
                    }
                }
            } catch (_: IllegalStateException) {
                FLog.v(TAG, "rcd not yet online")
                synchronized(availableLock) {
                    if (isShutdown) return false
                    try {
                        val remainMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).coerceIn(1L, 150L)
                        availableLock.wait(remainMs)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return false
                    }
                }
            }
        }
        return false
    }

    fun getLocalRcd(): RcloneRcd? {
        synchronized(availableLock) {
            if (isShutdown || VaultManager.isLocked(applicationContext)) {
                return null
            }
            var current = rcloneRcd
            if (current == null || !current.isAlive) {
                available = false
                current?.stopRcd()
                FLog.d(TAG, "Creating rcd process")
                current = RcloneRcd(applicationContext, this)
                current.startRcd()
                rcloneRcd = current
            }
            return current
        }
    }

    private fun setNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW).apply {
                description = getString(R.string.rcd_service_notification_channel_description)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    class RcdServiceAction : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            FLog.d(TAG, "Broadcast received")
            val action = intent?.action
            if (action == null) {
                FLog.w(TAG, "Empty action received, something has gone wrong")
                return
            }
            when (action) {
                ACTION_STOP_ALL -> {
                    FLog.d(TAG, "Requesting shutdown of RcdService")
                    stopActiveProcess()
                    context.stopService(Intent(context, RcdService::class.java))
                }
                ACTION_PAUSE -> FLog.w(TAG, "Pause not implemented")
                else -> FLog.e(TAG, "Unknown action '%s' received. Check your code.", action)
            }
        }

        companion object {
            const val ACTION_STOP_ALL = "ca.pkay.rcloneexplorer.RcdService.Stop"
            const val ACTION_PAUSE = "ca.pkay.rcloneexplorer.RcdService.Pause"
        }
    }

    companion object {
        private const val TAG = "RcdService"
        private const val CHANNEL_ID = "ca.pkay.rcexplorer.rcd_channel"
        private const val CHANNEL_NAME = "Rclone"
        private const val PERSISTENT_NOTIFICATION_ID = 200
        const val ACTION_START_FOREGROUND = "ca.pkay.rcloneexplorer.RcdService.StartForeground"
        const val ACTION_STOP_FOREGROUND = "ca.pkay.rcloneexplorer.RcdService.StopForeground"
        private const val ALIVE_SECONDS_LOW = 60
        private const val ALIVE_SECONDS_CRITICAL = 30
        private val activeInstanceRef = AtomicReference<RcdService?>(null)

        @JvmStatic
        fun stopActiveProcess() {
            val instance = activeInstanceRef.getAndSet(null) ?: return
            instance.shutdown()
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    instance.stopForeground(Service.STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    instance.stopForeground(true)
                }
                instance.stopSelf()
            } catch (_: Exception) {
            }
        }
    }
}
