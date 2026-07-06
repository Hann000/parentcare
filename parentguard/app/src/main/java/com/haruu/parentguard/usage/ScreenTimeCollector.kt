package com.haruu.parentguard.usage

import android.app.usage.UsageStats
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import com.haruu.parentguard.network.ParentCareApiClient
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

class ScreenTimeCollector(private val context: Context) {

    fun collectToday(): List<ParentCareApiClient.ScreenTimeEntry> {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyList()

        val zone = ZoneId.systemDefault()
        val start = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = System.currentTimeMillis()

        val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, end)
        if (stats.isNullOrEmpty()) return emptyList()

        val pm = context.packageManager
        return stats
            .filter { it.totalTimeInForeground > TimeUnit.MINUTES.toMillis(1) }
            .sortedByDescending { it.totalTimeInForeground }
            .take(30)
            .mapNotNull { stat ->
                val label = resolveLabel(pm, stat.packageName) ?: stat.packageName
                ParentCareApiClient.ScreenTimeEntry(
                    packageName = stat.packageName,
                    appName = label,
                    durationSeconds = TimeUnit.MILLISECONDS.toSeconds(stat.totalTimeInForeground).toInt(),
                )
            }
    }

    private fun resolveLabel(pm: PackageManager, packageName: String): String? = runCatching {
        val info = pm.getApplicationInfo(packageName, 0)
        pm.getApplicationLabel(info).toString()
    }.getOrNull()
}
