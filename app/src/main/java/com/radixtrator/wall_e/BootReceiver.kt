package com.radixtrator.wall_e

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.util.Log
import com.radixtrator.wall_e.data.AppStore
import com.radixtrator.wall_e.data.UriGrants

/**
 * Re-arms everything the system forgets:
 * - after a reboot (alarms and geofences are gone),
 * - after an app update (MY_PACKAGE_REPLACED),
 * - when location is switched back on (PROVIDERS_CHANGED / MODE_CHANGED; Play services drops
 *   all geofences while location is off). Android 8+ does not deliver these two to manifest
 *   receivers, so [GeofenceManager.onGeofencesLost] also schedules a periodic retry.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        Log.d(TAG, "Received action: $action")

        val isStartup = action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED
        val isLocationChange = action == LocationManager.PROVIDERS_CHANGED_ACTION ||
            action == LocationManager.MODE_CHANGED_ACTION
        if (!isStartup && !isLocationChange) return

        if (isStartup) {
            if (AppStore.loadAlbums(context).isNotEmpty()) {
                Log.d(TAG, "Restarting wallpaper timer")
                WallpaperScheduler.start(context)
            }
            // Release photo grants left over from removals the app could not finish.
            UriGrants.scheduleRelease(context)
        } else if (!GeofenceManager.isLocationEnabled(context)) {
            return // Location switched off; nothing to re-register until it comes back.
        }

        val rules = AppStore.loadLocationRules(context)
        if (rules.none { it.isEnabled }) {
            Log.d(TAG, "No enabled location rules")
            return
        }

        // Registering geofences is asynchronous; keep the receiver alive until Play services
        // has answered, or the process may be killed half-way.
        Log.d(TAG, "Re-registering geofences (${rules.count { it.isEnabled }} enabled rules)")
        val pending = goAsync()
        try {
            GeofenceManager(context).setupGeofences(rules, forceReRegister = true)
                .addOnCompleteListener { pending.finish() }
        } catch (e: Exception) {
            Log.e(TAG, "Could not re-register geofences", e)
            pending.finish()
        }
    }

    companion object {
        private const val TAG = "BootReceiver"
    }
}
