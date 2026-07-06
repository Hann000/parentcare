package com.haruu.parentguard.policy

import android.location.Location
import com.haruu.parentguard.network.EventReporter
import com.haruu.parentguard.network.ParentCareApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class GeofenceChecker(
    private val store: PolicyStore,
    private val api: ParentCareApiClient,
    private val reporter: EventReporter,
    private val scope: CoroutineScope,
) {

    fun onLocationUpdate(location: Location) {
        val zones = store.getGeofences()
        if (zones.isEmpty()) return

        for (zone in zones) {
            val results = FloatArray(1)
            Location.distanceBetween(
                location.latitude, location.longitude,
                zone.latitude, zone.longitude,
                results,
            )
            val inside = results[0] <= zone.radiusMeters
            val wasInside = store.isInsideGeofence(zone.id)

            if (inside && !wasInside) {
                store.setInsideGeofence(zone.id, true)
                report(zone, "enter", location)
            } else if (!inside && wasInside) {
                store.setInsideGeofence(zone.id, false)
                report(zone, "exit", location)
            }
        }
    }

    private fun report(zone: GeofenceZone, event: String, location: Location) {
        scope.launch {
            reporter.reportGeofence(zone.name, event, location.latitude, location.longitude)
            api.reportGeofenceEvent(zone.id, event, location.latitude, location.longitude)
        }
    }
}
