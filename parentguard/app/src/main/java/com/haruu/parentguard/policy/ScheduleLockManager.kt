package com.haruu.parentguard.policy

import java.util.Calendar

object ScheduleLockManager {

    private val SLEEP_WHITELIST = setOf(
        "com.haruu.parentguard",
        "com.android.dialer",
        "com.google.android.dialer",
        "com.samsung.android.dialer",
        "com.android.contacts",
        "com.google.android.contacts",
        "com.android.mms",
        "com.google.android.apps.messaging",
    )

    private val STUDY_WHITELIST = setOf(
        "com.haruu.parentguard",
        "com.google.android.apps.classroom",
        "com.duolingo",
        "com.microsoft.office.officehubrow",
        "com.google.android.apps.docs",
        "com.android.dialer",
        "com.google.android.dialer",
        "com.android.contacts",
        "com.google.android.contacts",
    )

    fun activeMode(schedules: List<ScheduleRule>): String? {
        val now = currentMinutes()
        val day = todayDayIndex()
        for (rule in schedules) {
            if (day !in rule.days) continue
            if (isInTimeRange(now, rule.startMinutes, rule.endMinutes)) {
                return rule.mode
            }
        }
        return null
    }

    fun isPackageAllowedInMode(packageName: String, mode: String, rule: ScheduleRule?): Boolean {
        val whitelist = when (mode) {
            "sleep" -> SLEEP_WHITELIST + (rule?.whitelistPackages ?: emptySet())
            "study" -> STUDY_WHITELIST + (rule?.whitelistPackages ?: emptySet())
            else -> return true
        }
        return whitelist.any { packageName.equals(it, ignoreCase = true) } ||
            packageName.contains("dialer", ignoreCase = true) ||
            packageName.contains("contacts", ignoreCase = true) ||
            packageName.contains("messaging", ignoreCase = true)
    }

    fun findActiveRule(schedules: List<ScheduleRule>): ScheduleRule? {
        val mode = activeMode(schedules) ?: return null
        val now = currentMinutes()
        val day = todayDayIndex()
        return schedules.firstOrNull { rule ->
            rule.mode == mode && day in rule.days &&
                isInTimeRange(now, rule.startMinutes, rule.endMinutes)
        }
    }

    private fun todayDayIndex(): Int = when (Calendar.getInstance().get(Calendar.DAY_OF_WEEK)) {
        Calendar.SUNDAY -> 0
        Calendar.MONDAY -> 1
        Calendar.TUESDAY -> 2
        Calendar.WEDNESDAY -> 3
        Calendar.THURSDAY -> 4
        Calendar.FRIDAY -> 5
        Calendar.SATURDAY -> 6
        else -> 0
    }

    private fun currentMinutes(): Int {
        val cal = Calendar.getInstance()
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }

    private fun isInTimeRange(now: Int, start: Int, end: Int): Boolean {
        return if (start <= end) now in start until end else now >= start || now < end
    }
}
