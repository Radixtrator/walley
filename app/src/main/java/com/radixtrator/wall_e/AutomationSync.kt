package com.radixtrator.wall_e

import android.content.Context
import com.radixtrator.wall_e.data.AppStore
import com.radixtrator.wall_e.permissions.PermissionsManager

/**
 * Brings geofences and the time-rule scheduler in line with the stored rules.
 * Never asks for permissions, so it is safe to call from anywhere (e.g. after a restore).
 * Geofences are diffed against what is registered, so calling this repeatedly is cheap and
 * does not re-fire ENTER for unchanged places.
 */
object AutomationSync {

    fun resync(context: Context) {
        val locationRules = AppStore.loadLocationRules(context)
        when {
            locationRules.none { it.isEnabled } -> GeofenceManager(context).removeAllGeofences()
            PermissionsManager.canRunLocationRules(context) ->
                GeofenceManager(context).setupGeofences(locationRules)
            // Otherwise the Rules tab shows a banner explaining what permission is missing.
            // Play services drops geofences without permission; re-add them all once it's back.
            else -> GeofenceManager.forgetRegistered(context)
        }

        if (AppStore.loadTimeRules(context).any { it.isEnabled }) {
            TimeRuleScheduler.schedulePeriodicCheck(context)
            TimeRuleScheduler.triggerImmediateCheck(context)
        } else {
            TimeRuleScheduler.cancelPeriodicCheck(context)
        }
    }
}
