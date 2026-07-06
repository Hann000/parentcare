package com.haruu.parentguard.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import com.haruu.parentguard.lock.AppLockManager
import com.haruu.parentguard.ui.AppLockActivity

class AppLockAccessibilityService : AccessibilityService() {

    private lateinit var lockManager: AppLockManager
    private var lastBlockedPackage: String? = null
    private var lastBlockTime = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        lockManager = AppLockManager.from(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val packageName = event.packageName?.toString() ?: return

        if (AppLockManager.IGNORE_PACKAGES.contains(packageName)) return
        if (!lockManager.isLocked(packageName)) return

        val now = System.currentTimeMillis()
        if (packageName == lastBlockedPackage && now - lastBlockTime < DEBOUNCE_MS) return
        lastBlockedPackage = packageName
        lastBlockTime = now

        performGlobalAction(GLOBAL_ACTION_HOME)

        val intent = Intent(this, AppLockActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            putExtra(AppLockActivity.EXTRA_PACKAGE, packageName)
        }
        startActivity(intent)
    }

    override fun onInterrupt() = Unit

    companion object {
        private const val DEBOUNCE_MS = 1500L

        fun isEnabled(context: android.content.Context): Boolean {
            val enabled = android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val component = android.content.ComponentName(
                context,
                AppLockAccessibilityService::class.java
            )
            return enabled.split(':').any { it.contains(component.flattenToString(), ignoreCase = true) }
        }
    }
}
