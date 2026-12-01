package com.radixtrator.wall_e

import android.content.Context
import com.radixtrator.wall_e.data.AppStore
import com.radixtrator.wall_e.permissions.PermissionsManager

/**
 * Brings geofences and the time-rule scheduler in line with the stored rules.
 * Never asks for permissions, so it is safe to call from anywhere (e.g. after a restore).
 */
object AutomationSync {

    fun resync(context: Context) {
        val locationRules = AppStore.loadLocationRules(context)
        val geofences = GeofenceManager(context)
        when {
            locationRules.none { it.isEnabled } -> geofences.removeAllGeofences()
            PermissionsManager.canRunLocationRules(context) -> geofences.setupGeofences(locationRules)
            // Otherwise the Rules tab shows a banner explaining what permission is missing.
        }

        if (AppStore.loadTimeRules(context).any { it.isEnabled }) {
            TimeRuleScheduler.schedulePeriodicCheck(context)
            TimeRuleScheduler.triggerImmediateCheck(context)
        } else {
            TimeRuleScheduler.cancelPeriodicCheck(context)
        }
    }
}
