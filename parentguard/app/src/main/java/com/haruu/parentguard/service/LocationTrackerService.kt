package com.haruu.parentguard.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import com.haruu.parentguard.MainActivity
import com.haruu.parentguard.R
import com.haruu.parentguard.data.PrefsManager
import com.haruu.parentguard.network.EventReporter
import com.haruu.parentguard.network.ParentCareApiClient
import com.haruu.parentguard.policy.GeofenceChecker
import com.haruu.parentguard.policy.PolicyStore
import com.haruu.parentguard.util.BatteryHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class LocationTrackerService : Service(), LocationListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var prefs: PrefsManager
    private lateinit var reporter: EventReporter
    private lateinit var geofenceChecker: GeofenceChecker
    private lateinit var locationManager: LocationManager

    private var lastSentTime = 0L
    private var lastSentLat = 0.0
    private var lastSentLng = 0.0

    override fun onCreate() {
        super.onCreate()
        prefs = PrefsManager.from(this)
        reporter = EventReporter(prefs)
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        val policyStore = PolicyStore.from(this)
        val api = ParentCareApiClient(prefs)
        geofenceChecker = GeofenceChecker(policyStore, api, reporter, scope)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!prefs.gpsEnabled) {
            stopSelf()
            return START_NOT_STICKY
        }

        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification())

        if (!hasLocationPermission()) {
            stopSelf()
            return START_NOT_STICKY
        }

        startTracking()
        return START_STICKY
    }

    private fun startTracking() {
        val intervalMs = prefs.gpsIntervalSeconds * 1000L
        val minDistance = 15f

        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).forEach { provider ->
            if (!locationManager.isProviderEnabled(provider)) return@forEach
            try {
                locationManager.requestLocationUpdates(
                    provider,
                    intervalMs,
                    minDistance,
                    this,
                    Looper.getMainLooper()
                )
            } catch (_: SecurityException) {
            }
        }

        locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { sendIfNeeded(it, force = true) }
            ?: locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)?.let {
                sendIfNeeded(it, force = true)
            }
    }

    override fun onLocationChanged(location: Location) {
        geofenceChecker.onLocationUpdate(location)
        sendIfNeeded(location, force = false)
    }

    private fun sendIfNeeded(location: Location, force: Boolean) {
        val now = System.currentTimeMillis()
        val intervalMs = prefs.gpsIntervalSeconds * 1000L
        val movedSignificantly = distanceMeters(
            lastSentLat, lastSentLng,
            location.latitude, location.longitude
        ) >= 50.0

        if (!force && now - lastSentTime < intervalMs && !movedSignificantly) return

        lastSentTime = now
        lastSentLat = location.latitude
        lastSentLng = location.longitude

        scope.launch {
            reporter.reportLocation(
                latitude = location.latitude,
                longitude = location.longitude,
                accuracy = location.accuracy,
                speed = location.speed,
                batteryLevel = BatteryHelper.level(this@LocationTrackerService),
            )
        }
    }

    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    override fun onDestroy() {
        locationManager.removeUpdates(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun hasLocationPermission(): Boolean {
        val fine = ActivityCompat.checkSelfPermission(
            this, android.Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine
    }

    private fun buildNotification(): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.gps_fg_title))
            .setContentText(getString(R.string.gps_fg_body))
            .setSmallIcon(R.drawable.ic_shield)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.gps_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        if (lat1 == 0.0 && lng1 == 0.0) return Double.MAX_VALUE
        val results = FloatArray(1)
        Location.distanceBetween(lat1, lng1, lat2, lng2, results)
        return results[0].toDouble()
    }

    companion object {
        private const val CHANNEL_ID = "parentguard_gps"
        private const val NOTIFICATION_ID = 1002

        fun start(context: Context) {
            val intent = Intent(context, LocationTrackerService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LocationTrackerService::class.java))
        }
    }
}
