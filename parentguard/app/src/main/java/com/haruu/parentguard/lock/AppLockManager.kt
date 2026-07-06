package com.haruu.parentguard.lock

import android.content.Context
import com.haruu.parentguard.data.PrefsManager

class AppLockManager(
    private val context: Context,
    private val prefs: PrefsManager = PrefsManager.from(context),
) {

    fun isAppLockEnabled(): Boolean = prefs.appLockEnabled

    fun isLocked(packageName: String): Boolean {
        if (prefs.isSystemExempt(packageName)) return false

        val schedules = com.haruu.parentguard.policy.PolicyStore.from(context).getSchedules()
        val activeRule = com.haruu.parentguard.policy.ScheduleLockManager.findActiveRule(schedules)
        val activeMode = activeRule?.mode
        if (activeMode != null) {
            if (!com.haruu.parentguard.policy.ScheduleLockManager
                    .isPackageAllowedInMode(packageName, activeMode, activeRule)
            ) {
                return !isTemporarilyUnlocked(packageName)
            }
        }

        if (!prefs.appLockEnabled) return false
        if (!prefs.lockedPackages.contains(packageName)) return false
        return !isTemporarilyUnlocked(packageName)
    }

    fun isTemporarilyUnlocked(packageName: String): Boolean {
        val expires = prefs.getUnlockExpiry(packageName)
        return expires > System.currentTimeMillis()
    }

    fun grantTemporaryUnlock(packageName: String) {
        val expires = System.currentTimeMillis() + prefs.unlockSessionMinutes * 60_000L
        prefs.setUnlockExpiry(packageName, expires)
        UnlockCodeStore.from(context).clear(packageName)
    }

    fun revokeAllUnlocks() {
        prefs.clearAllUnlockSessions()
    }

    companion object {
        val IGNORE_PACKAGES = setOf(
            "com.haruu.parentguard",
            "com.android.systemui",
            "com.android.settings",
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.android.vending",
            "com.google.android.gms",
            "com.android.launcher",
            "com.android.launcher3",
            "com.google.android.apps.nexuslauncher",
            "com.miui.home",
            "com.sec.android.app.launcher",
            "com.oppo.launcher",
            "com.huawei.android.launcher",
        )

        fun from(context: Context) = AppLockManager(context.applicationContext)
    }
}
