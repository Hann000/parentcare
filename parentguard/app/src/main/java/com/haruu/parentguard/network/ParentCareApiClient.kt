package com.haruu.parentguard.network

import com.haruu.parentguard.data.PrefsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class ParentCareApiClient(
    private val prefs: PrefsManager,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build(),
) {
    val isPaired: Boolean get() = prefs.deviceToken.isNotBlank() && prefs.serverUrl.isNotBlank()

    suspend fun pair(code: String, deviceLabel: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().apply {
                put("code", code.uppercase())
                put("device_label", deviceLabel)
            }
            val resp = post("/api/pair/confirm", body, auth = false)
            prefs.deviceToken = resp.getString("device_token")
            prefs.childName = resp.optString("child_name", "")
        }
    }

    suspend fun sendNotification(payload: NotificationPayload, riskLevel: String, riskCategory: String?) {
        if (!isPaired) return
        val body = JSONObject().apply {
            put("app_name", payload.appName)
            put("package_name", payload.packageName)
            put("title", payload.title)
            put("body", payload.text)
            put("big_text", payload.bigText ?: "")
            put("event_type", payload.event)
        }
        post("/api/device/notification", body)
    }

    suspend fun sendLocation(
        latitude: Double,
        longitude: Double,
        accuracy: Float,
        speed: Float,
        batteryLevel: Int,
    ) {
        if (!isPaired) return
        val body = JSONObject().apply {
            put("latitude", latitude)
            put("longitude", longitude)
            put("accuracy", accuracy)
            put("speed", speed)
            put("battery_level", batteryLevel)
        }
        post("/api/device/location", body)
    }

    suspend fun sendAlert(
        alertType: String,
        message: String,
        latitude: Double? = null,
        longitude: Double? = null,
        batteryLevel: Int = 0,
    ) {
        if (!isPaired) return
        val body = JSONObject().apply {
            put("alert_type", alertType)
            put("message", message)
            if (latitude != null) put("latitude", latitude)
            if (longitude != null) put("longitude", longitude)
            put("battery_level", batteryLevel)
        }
        post("/api/device/alert", body)
    }

    suspend fun sendUnlockRequest(appName: String, packageName: String, code: String) {
        if (!isPaired) return
        sendAlert(
            alertType = "unlock_request",
            message = "Permintaan buka $appName. Kode: $code",
        )
    }

    suspend fun sendScreenTime(logDate: String, entries: List<ScreenTimeEntry>) {
        if (!isPaired || entries.isEmpty()) return
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(JSONObject().apply {
                put("package_name", e.packageName)
                put("app_name", e.appName)
                put("duration_seconds", e.durationSeconds)
            })
        }
        val body = JSONObject().apply {
            put("log_date", logDate)
            put("entries", arr)
        }
        post("/api/device/screen-time", body)
    }

    suspend fun heartbeat(batteryLevel: Int) {
        if (!isPaired) return
        post("/api/device/heartbeat", JSONObject().put("battery_level", batteryLevel))
    }

    suspend fun fetchRules(): Result<String> = withContext(Dispatchers.IO) {
        if (!isPaired) return@withContext Result.failure(IllegalStateException("Belum paired"))
        runCatching {
            val url = prefs.serverUrl.trimEnd('/') + "/api/device/rules"
            val request = Request.Builder()
                .url(url)
                .header("X-Device-Token", prefs.deviceToken)
                .get()
                .build()
            client.newCall(request).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                text
            }
        }
    }

    suspend fun reportGeofenceEvent(
        geofenceId: Int,
        eventType: String,
        latitude: Double,
        longitude: Double,
    ) {
        if (!isPaired) return
        val body = JSONObject().apply {
            put("geofence_id", geofenceId)
            put("event_type", eventType)
            put("latitude", latitude)
            put("longitude", longitude)
        }
        post("/api/device/geofence-event", body)
    }

    private suspend fun post(path: String, body: JSONObject, auth: Boolean = true): JSONObject =
        withContext(Dispatchers.IO) {
            val url = prefs.serverUrl.trimEnd('/') + path
            val builder = Request.Builder()
                .url(url)
                .post(body.toString().toRequestBody(JSON))
            if (auth) {
                builder.header("X-Device-Token", prefs.deviceToken)
            }
            client.newCall(builder.build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("HTTP ${resp.code}: $text")
                if (text.isBlank()) JSONObject() else JSONObject(text)
            }
        }

    data class ScreenTimeEntry(
        val packageName: String,
        val appName: String,
        val durationSeconds: Int,
    )

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
