package com.radixtrator.wall_e

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.radixtrator.wall_e.permissions.PermissionsManager
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingClient
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.radixtrator.wall_e.data.LocationRule

class GeofenceManager(private val context: Context) {

    private val geofencingClient: GeofencingClient = LocationServices.getGeofencingClient(context)

    private val geofencePendingIntent: PendingIntent by lazy {
        val intent = Intent(context, GeofenceBroadcastReceiver::class.java)
        PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
    }

    @SuppressLint("MissingPermission")
    fun setupGeofences(rules: List<LocationRule>) {
        if (!hasLocationPermission()) {
            Log.e(TAG, "Location permission not granted")
            return
        }

        val enabledRules = rules.filter { it.isEnabled }
        if (enabledRules.isEmpty()) {
            Log.d(TAG, "No enabled rules to set up")
            removeAllGeofences()
            return
        }

        val geofences = enabledRules.map { rule ->
            Geofence.Builder()
                .setRequestId(rule.id.toString())
                .setCircularRegion(
                    rule.latitude,
                    rule.longitude,
                    rule.radiusMeters
                )
                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
                .setLoiteringDelay(5000) // 5 seconds to avoid false triggers
                .build()
        }

        val geofencingRequest = GeofencingRequest.Builder()
            .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER)
            .addGeofences(geofences)
            .build()

        // Both calls are async against the same PendingIntent, so the add has to wait for the
        // remove. Firing them together let the removal land last and wipe the new geofences.
        geofencingClient.removeGeofences(geofencePendingIntent)
            .addOnCompleteListener {
                geofencingClient.addGeofences(geofencingRequest, geofencePendingIntent)
                    .addOnSuccessListener {
                        Log.d(TAG, "Successfully added ${geofences.size} geofences")
                    }
                    .addOnFailureListener { e ->
                        Log.e(TAG, "Failed to add geofences", e)
                        AppLogger.e("Failed to register geofences: ${e.message}")
                    }
            }
    }

    fun removeAllGeofences() {
        geofencingClient.removeGeofences(geofencePendingIntent)
            .addOnSuccessListener {
                Log.d(TAG, "Successfully removed all geofences")
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to remove geofences", e)
            }
    }

    /**
     * Background location is a separate grant only from Android 10. Requiring it unconditionally
     * meant geofences were never registered at all on Android 7-9, where the permission does not
     * exist and can never be granted.
     */
    private fun hasLocationPermission(): Boolean =
        PermissionsManager.canRunLocationRules(context)

    companion object {
        private const val TAG = "GeofenceManager"
    }
}
