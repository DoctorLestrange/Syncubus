package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import android.util.Log
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import java.util.Random
import kotlin.math.abs

class SyncManager(private var mContext: Context) {

    companion object {
        const val TAG_SYNC = "syncubus_sync_work"
    }

    fun queue(trigger: Trigger) {
        queue(trigger.triggerTarget)
    }

    fun queue(task: Task) {
        queue(task.id)
    }

    fun queue(taskID: Long) {
        val uploadWorkRequest = OneTimeWorkRequestBuilder<SyncWorker>()

        val data = Data.Builder()
        data.putLong(SyncWorker.TASK_ID, taskID)

        uploadWorkRequest.setInputData(data.build())
        uploadWorkRequest.addTag(TAG_SYNC)
        uploadWorkRequest.addTag(taskID.toString())
        WorkManager.getInstance(mContext)
            .enqueueUniqueWork("sync_task_$taskID", ExistingWorkPolicy.KEEP, uploadWorkRequest.build())
    }

    fun queueEphemeral(task: Task) {
        // Keep ephemeral task IDs strictly negative so they never collide with DB task IDs or show Retry.
        val raw = Random().nextLong()
        task.id = if (raw == Long.MIN_VALUE) -1L else -abs(raw).coerceAtLeast(1L)
        val uploadWorkRequest = OneTimeWorkRequestBuilder<SyncWorker>()

        val data = Data.Builder()
        data.putString(SyncWorker.TASK_EPHEMERAL, task.asJSON().toString())

        uploadWorkRequest.setInputData(data.build())
        uploadWorkRequest.addTag(TAG_SYNC)
        uploadWorkRequest.addTag(task.id.toString())
        work(uploadWorkRequest.build())
    }

    private fun work(request: WorkRequest) {
        WorkManager.getInstance(mContext)
            .enqueue(request)
    }

    fun cancel() {
        WorkManager.getInstance(mContext)
            .cancelAllWorkByTag(TAG_SYNC)
    }

    fun cancel(tag: String) {
        Log.d("SyncManager", "CANCEL $tag")
        WorkManager
            .getInstance(mContext)
            .cancelAllWorkByTag(tag)
    }
}
