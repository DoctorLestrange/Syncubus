package ca.pkay.rcloneexplorer.BroadcastReceivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import ca.pkay.rcloneexplorer.Services.TriggerService

class BootReciever : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent != null && intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val appCtx = context.applicationContext
            val pendingResult = goAsync()
            Thread {
                try {
                    TriggerService(appCtx).queueTrigger()
                } finally {
                    pendingResult.finish()
                }
            }.start()
        }
    }
}
