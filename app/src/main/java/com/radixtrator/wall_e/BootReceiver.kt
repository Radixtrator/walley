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
 * - after a reboot (alarms and proximity alerts are gone),
 * - after an app update (MY_PACKAGE_REPLACED; the alerts go with the old version),
 * - when location is switched back on (PROVIDERS_CHANGED / MODE_CHANGED), to add any alert
 *   that failed while it was off. Android 8+ rarely delivers these two to manifest receivers;
 *   the Rules tab and [AutomationSync] catch up then.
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

        Log.d(TAG, "Re-registering proximity alerts (${rules.count { it.isEnabled }} enabled rules)")
        try {
            GeofenceManager(context).setupGeofences(rules, forceReRegister = isStartup)
        } catch (e: Exception) {
            Log.e(TAG, "Could not re-register proximity alerts", e)
        }
    }

    companion object {
        private const val TAG = "BootReceiver"
    }
}
