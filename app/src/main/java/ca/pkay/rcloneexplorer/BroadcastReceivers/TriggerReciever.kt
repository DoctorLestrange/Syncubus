package ca.pkay.rcloneexplorer.BroadcastReceivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.util.FLog

class TriggerReciever : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        FLog.e(TAG, "Recieved Intent")

        if (intent == null || intent.action != TriggerService.TRIGGER_RECIEVE) {
            return
        }
        val id = intent.getLongExtra(TriggerService.TRIGGER_ID, -1L)
        FLog.e(TAG, "Start Trigger: $id")
        if (id == -1L) {
            return
        }

        val service = Intent(context, TriggerService::class.java).apply {
            action = TriggerService.TRIGGER_RECIEVE
            putExtra(TriggerService.TRIGGER_ID, id)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(service)
            } else {
                context.startService(service)
            }
        } catch (e: IllegalStateException) {
            // API 31-34 throws ForegroundServiceStartNotAllowedException for inexact repeating alarms in background
            FLog.e(TAG, "Cannot start TriggerService from background (triggerId=$id)", e)
        }
    }

    companion object {
        private const val TAG = "TriggerReciever"
    }
}
