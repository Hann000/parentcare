package com.haruu.parentguard.network

import com.haruu.parentguard.data.PrefsManager
import com.haruu.parentguard.risk.RiskAnalyzer

/**
 * Mengirim event ke Discord webhook DAN server ParentCare (dashboard orang tua).
 */
class EventReporter(
    private val prefs: PrefsManager,
    private val discord: DiscordWebhookSender = DiscordWebhookSender(prefs),
    private val api: ParentCareApiClient = ParentCareApiClient(prefs),
    private val riskAnalyzer: RiskAnalyzer = RiskAnalyzer(),
) {
    suspend fun reportNotification(payload: NotificationPayload) {
        discord.sendNotification(payload)
        val risk = riskAnalyzer.analyze(payload.title, payload.text, payload.bigText)
        api.sendNotification(payload, risk.level, risk.category)
    }

    suspend fun reportLocation(
        latitude: Double,
        longitude: Double,
        accuracy: Float,
        speed: Float,
        batteryLevel: Int,
    ) {
        discord.sendLocation(latitude, longitude, accuracy, speed)
        api.sendLocation(latitude, longitude, accuracy, speed, batteryLevel)
    }

    suspend fun reportUnlockCode(appName: String, packageName: String, code: String) {
        discord.sendUnlockCode(appName, packageName, code)
        api.sendUnlockRequest(appName, packageName, code)
    }

    suspend fun reportSos(message: String, lat: Double?, lng: Double?, battery: Int) {
        discord.sendSos(message, lat, lng, battery)
        api.sendAlert("sos", message, lat, lng, battery)
    }

    suspend fun reportGeofence(zoneName: String, event: String, lat: Double, lng: Double) {
        val action = if (event == "enter") "masuk" else "keluar"
        val msg = "Anak $action zona $zoneName"
        discord.sendGeofenceAlert(msg, lat, lng)
    }

    suspend fun heartbeat(battery: Int) {
        api.heartbeat(battery)
    }
}
