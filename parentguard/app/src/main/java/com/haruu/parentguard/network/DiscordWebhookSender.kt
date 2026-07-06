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
import java.time.Instant
import java.util.concurrent.TimeUnit

data class NotificationPayload(
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val bigText: String? = null,
    val subText: String? = null,
    val category: String? = null,
    val event: String = "posted",
)

class DiscordWebhookSender(
    private val prefs: PrefsManager,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build(),
) {

    suspend fun sendTest(): Result<Unit> {
        val embed = JSONObject().apply {
            put("title", "ParentCare Terhubung")
            put("description", "Webhook Discord berhasil dikonfigurasi untuk **${prefs.deviceLabel}**.")
            put("color", COLOR_SUCCESS)
            put("timestamp", Instant.now().toString())
            put("footer", JSONObject().put("text", "ParentCare"))
        }
        return sendEmbed(embed, content = "✅ Test koneksi ParentCare")
    }

    suspend fun sendNotification(payload: NotificationPayload): Result<Unit> = withContext(Dispatchers.IO) {
        val url = prefs.webhookUrl
        if (url.isBlank()) return@withContext Result.failure(IllegalStateException("Webhook kosong"))
        if (!url.startsWith("https://discord.com/api/webhooks/") &&
            !url.startsWith("https://discordapp.com/api/webhooks/")
        ) {
            return@withContext Result.failure(IllegalStateException("URL webhook tidak valid"))
        }

        val fields = JSONArray()
        if (payload.title.isNotBlank()) {
            fields.put(field("Judul", truncate(payload.title, 500)))
        }
        if (payload.text.isNotBlank()) {
            fields.put(field("Isi", truncate(payload.text, 1000)))
        }
        if (prefs.includeBigText && !payload.bigText.isNullOrBlank() && payload.bigText != payload.text) {
            fields.put(field("Detail", truncate(payload.bigText, 1000)))
        }
        if (!payload.subText.isNullOrBlank()) {
            fields.put(field("Sub", truncate(payload.subText, 300)))
        }
        fields.put(field("Paket", "`${payload.packageName}`", inline = true))
        if (!payload.category.isNullOrBlank()) {
            fields.put(field("Kategori", payload.category, inline = true))
        }
        fields.put(field("Event", payload.event, inline = true))

        val eventEmoji = when (payload.event) {
            "removed" -> "🗑️"
            "posted" -> "📩"
            else -> "📱"
        }

        val embed = JSONObject().apply {
            put("title", "$eventEmoji ${payload.appName}")
            put("color", if (payload.event == "removed") COLOR_MUTED else COLOR_PRIMARY)
            put("fields", fields)
            put("timestamp", Instant.now().toString())
            put(
                "footer",
                JSONObject().put("text", "ParentCare · ${prefs.deviceLabel}")
            )
        }

        sendEmbed(embed)
    }

    suspend fun sendUnlockCode(appName: String, packageName: String, code: String): Result<Unit> {
        val embed = JSONObject().apply {
            put("title", "🔒 Permintaan Buka Aplikasi")
            put("description", "Anak mencoba membuka **$appName**.\n\nKode buka: **`$code`**\n\nBerikan kode ini ke anak. Kode berlaku 10 menit.")
            put("color", COLOR_WARNING)
            put(
                "fields",
                JSONArray().apply {
                    put(field("Aplikasi", appName, inline = true))
                    put(field("Paket", "`$packageName`", inline = true))
                    put(
                        field(
                            "Durasi buka",
                            "${prefs.unlockSessionMinutes} menit setelah kode benar",
                            inline = false
                        )
                    )
                }
            )
            put("timestamp", Instant.now().toString())
            put("footer", JSONObject().put("text", "ParentCare · ${prefs.deviceLabel}"))
        }
        return sendEmbed(embed, content = "🔐 **Kode buka $appName: $code**")
    }

    suspend fun sendSos(
        message: String,
        latitude: Double?,
        longitude: Double?,
        batteryLevel: Int,
    ): Result<Unit> {
        val maps = if (latitude != null && longitude != null) {
            "https://maps.google.com/?q=$latitude,$longitude"
        } else "—"
        val embed = JSONObject().apply {
            put("title", "🆘 SOS DARURAT")
            put("description", message)
            put("color", COLOR_DANGER)
            put(
                "fields",
                JSONArray().apply {
                    put(field("Lokasi", maps, inline = false))
                    put(field("Baterai", "$batteryLevel%", inline = true))
                }
            )
            put("timestamp", Instant.now().toString())
            put("footer", JSONObject().put("text", "ParentCare · ${prefs.deviceLabel}"))
        }
        return sendEmbed(embed, content = "🆘 **SOS dari ${prefs.deviceLabel}**")
    }

    suspend fun sendGeofenceAlert(message: String, latitude: Double, longitude: Double): Result<Unit> {
        val maps = "https://maps.google.com/?q=$latitude,$longitude"
        val embed = JSONObject().apply {
            put("title", "📍 Geofence Alert")
            put("description", "$message\n[Lihat peta]($maps)")
            put("color", COLOR_WARNING)
            put("timestamp", Instant.now().toString())
            put("footer", JSONObject().put("text", "ParentCare · ${prefs.deviceLabel}"))
        }
        return sendEmbed(embed, content = "📍 **$message**")
    }

    suspend fun sendLocation(
        latitude: Double,
        longitude: Double,
        accuracy: Float,
        speed: Float,
    ): Result<Unit> {
        val mapsUrl = "https://maps.google.com/?q=$latitude,$longitude"
        val speedKmh = if (speed > 0) "${(speed * 3.6).toInt()} km/j" else "—"

        val embed = JSONObject().apply {
            put("title", "📍 Lokasi GPS")
            put("description", "[Buka di Google Maps]($mapsUrl)")
            put("color", COLOR_GPS)
            put(
                "fields",
                JSONArray().apply {
                    put(field("Latitude", String.format("%.6f", latitude), inline = true))
                    put(field("Longitude", String.format("%.6f", longitude), inline = true))
                    put(field("Akurasi", "${accuracy.toInt()} m", inline = true))
                    put(field("Kecepatan", speedKmh, inline = true))
                }
            )
            put("timestamp", Instant.now().toString())
            put("footer", JSONObject().put("text", "ParentCare · ${prefs.deviceLabel}"))
        }
        return sendEmbed(embed)
    }

    private suspend fun sendEmbed(embed: JSONObject, content: String? = null): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val bodyJson = JSONObject().apply {
                    if (!content.isNullOrBlank()) put("content", truncate(content, 2000))
                    put("embeds", JSONArray().put(embed))
                }

                val request = Request.Builder()
                    .url(prefs.webhookUrl)
                    .post(bodyJson.toString().toRequestBody(JSON_MEDIA))
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        error("Discord HTTP ${response.code}: ${response.body?.string()}")
                    }
                }
            }
        }

    private fun field(name: String, value: String, inline: Boolean = false): JSONObject =
        JSONObject().apply {
            put("name", name)
            put("value", value.ifBlank { "—" })
            put("inline", inline)
        }

    private fun truncate(text: String, max: Int): String =
        if (text.length <= max) text else text.take(max - 1) + "…"

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private const val COLOR_PRIMARY = 0x5865F2
        private const val COLOR_SUCCESS = 0x57F287
        private const val COLOR_MUTED = 0x99AAB5
        private const val COLOR_WARNING = 0xFEE75C
        private const val COLOR_GPS = 0xEB459E
        private const val COLOR_DANGER = 0xED4245
    }
}
