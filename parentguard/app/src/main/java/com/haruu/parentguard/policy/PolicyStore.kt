package com.haruu.parentguard.policy

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class GeofenceZone(
    val id: Int,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Int,
    val zoneType: String,
)

data class ScheduleRule(
    val id: Int,
    val mode: String,
    val days: Set<Int>,
    val startMinutes: Int,
    val endMinutes: Int,
    val whitelistPackages: Set<String>,
)

class PolicyStore(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveRulesJson(json: String) {
        prefs.edit().putString(KEY_RULES, json).apply()
    }

    fun getGeofences(): List<GeofenceZone> {
        val root = loadRoot() ?: return emptyList()
        val arr = root.optJSONArray("geofences") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            GeofenceZone(
                id = o.getInt("id"),
                name = o.optString("name"),
                latitude = o.getDouble("latitude"),
                longitude = o.getDouble("longitude"),
                radiusMeters = o.optInt("radius_meters", 200),
                zoneType = o.optString("zone_type", "custom"),
            )
        }
    }

    fun getSchedules(): List<ScheduleRule> {
        val root = loadRoot() ?: return emptyList()
        val arr = root.optJSONArray("schedules") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val days = o.optString("days", "1,2,3,4,5")
                .split(",")
                .mapNotNull { it.trim().toIntOrNull() }
                .toSet()
            val whitelist = mutableSetOf<String>()
            o.optJSONArray("whitelist_packages")?.let { wl ->
                for (j in 0 until wl.length()) whitelist.add(wl.getString(j))
            }
            ScheduleRule(
                id = o.getInt("id"),
                mode = o.optString("mode"),
                days = days,
                startMinutes = parseTime(o.optString("start_time", "00:00")),
                endMinutes = parseTime(o.optString("end_time", "23:59")),
                whitelistPackages = whitelist,
            )
        }
    }

    fun isInsideGeofence(geofenceId: Int): Boolean =
        prefs.getStringSet(KEY_INSIDE, emptySet())?.contains(geofenceId.toString()) == true

    fun setInsideGeofence(geofenceId: Int, inside: Boolean) {
        val current = prefs.getStringSet(KEY_INSIDE, emptySet())?.toMutableSet() ?: mutableSetOf()
        val key = geofenceId.toString()
        if (inside) current.add(key) else current.remove(key)
        prefs.edit().putStringSet(KEY_INSIDE, current).apply()
    }

    private fun loadRoot(): JSONObject? {
        val raw = prefs.getString(KEY_RULES, null) ?: return null
        return runCatching { JSONObject(raw) }.getOrNull()
    }

    private fun parseTime(time: String): Int {
        val parts = time.split(":")
        if (parts.size < 2) return 0
        return parts[0].toIntOrNull()?.times(60)?.plus(parts[1].toIntOrNull() ?: 0) ?: 0
    }

    companion object {
        private const val PREFS_NAME = "parentcare_policy"
        private const val KEY_RULES = "rules_json"
        private const val KEY_INSIDE = "inside_geofences"

        fun from(context: Context) = PolicyStore(context.applicationContext)
    }
}
