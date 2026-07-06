package com.haruu.parentguard.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.haruu.parentguard.data.PrefsManager
import com.haruu.parentguard.service.LocationTrackerService
import com.haruu.parentguard.service.MonitorForegroundService
import com.haruu.parentguard.service.NotificationForwarderService
import com.haruu.parentguard.service.SyncWorkerService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED &&
            intent?.action != "android.intent.action.QUICKBOOT_POWERON"
        ) {
            return
        }

        val prefs = PrefsManager.from(context)

        if (NotificationForwarderService.isEnabled(context)) {
            MonitorForegroundService.start(context)
        }

        if (prefs.gpsEnabled) {
            LocationTrackerService.start(context)
        }
        if (prefs.isPaired) {
            SyncWorkerService.start(context)
        }
    }
}
