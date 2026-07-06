package com.haruu.parentguard.service

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.haruu.parentguard.data.PrefsManager
import com.haruu.parentguard.network.EventReporter
import com.haruu.parentguard.network.NotificationPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class NotificationForwarderService : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var prefs: PrefsManager
    private lateinit var reporter: EventReporter

    override fun onCreate() {
        super.onCreate()
        prefs = PrefsManager.from(this)
        reporter = EventReporter(prefs)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        MonitorForegroundService.start(this)
        SyncWorkerService.start(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (!prefs.monitoringEnabled) return
        if (prefs.isPackageBlocked(sbn.packageName)) return
        if (shouldSkipNotification(sbn.notification)) return

        forward(sbn, event = "posted")
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        if (!prefs.monitoringEnabled || !prefs.forwardRemoved) return
        if (prefs.isPackageBlocked(sbn.packageName)) return

        forward(sbn, event = "removed")
    }

    private fun forward(sbn: StatusBarNotification, event: String) {
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()

        if (title.isBlank() && text.isBlank() && bigText.isNullOrBlank()) return

        val payload = NotificationPayload(
            packageName = sbn.packageName,
            appName = resolveAppName(sbn.packageName),
            title = title,
            text = text,
            bigText = bigText,
            subText = subText,
            category = sbn.notification.category,
            event = event,
        )

        scope.launch {
            reporter.reportNotification(payload)
        }
    }

    private fun resolveAppName(packageName: String): String = runCatching {
        val pm = packageManager
        val appInfo = pm.getApplicationInfo(packageName, 0)
        pm.getApplicationLabel(appInfo).toString()
    }.getOrDefault(packageName)

    private fun shouldSkipNotification(notification: Notification): Boolean {
        if (notification.flags and Notification.FLAG_ONGOING_EVENT != 0) {
            val category = notification.category
            if (category == Notification.CATEGORY_SERVICE ||
                category == Notification.CATEGORY_PROGRESS
            ) {
                return true
            }
        }
        return false
    }

    companion object {
        fun isEnabled(context: Context): Boolean {
            val component = android.content.ComponentName(
                context,
                NotificationForwarderService::class.java
            )
            val enabledListeners = android.provider.Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            return enabledListeners.split(':').any { it.contains(component.flattenToString()) }
        }
    }
}
