package com.radixtrator.wall_e

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingEvent
import com.radixtrator.wall_e.data.AppStore
import com.radixtrator.wall_e.data.LocationRule

class GeofenceBroadcastReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val geofencingEvent = GeofencingEvent.fromIntent(intent) ?: return

        if (geofencingEvent.hasError()) {
            val errorMessage = GeofenceStatusCodes.getStatusCodeString(geofencingEvent.errorCode)
            Log.e(TAG, "Geofence error: $errorMessage")
            if (geofencingEvent.errorCode == GeofenceStatusCodes.GEOFENCE_NOT_AVAILABLE) {
                // Location was switched off: Play services has dropped every geofence.
                GeofenceManager.onGeofencesLost(context)
            }
            return
        }

        val geofenceTransition = geofencingEvent.geofenceTransition
        val triggeringGeofences = geofencingEvent.triggeringGeofences ?: return

        Log.d(TAG, "Geofence transition: $geofenceTransition for ${triggeringGeofences.size} geofences")

        val rules = AppStore.loadLocationRules(context)
        var clearedActiveRule = false

        triggeringGeofences.forEach { geofence ->
            val ruleId = geofence.requestId.toLongOrNull() ?: return@forEach
            val rule = rules.find { it.id == ruleId } ?: return@forEach

            if (!rule.isEnabled) {
                Log.d(TAG, "Rule '${rule.locationName}' is disabled, skipping")
                return@forEach
            }

            // An arrive-rule fires on ENTER and ends on EXIT; a leave-rule is the other way round.
            val fires = when (geofenceTransition) {
                Geofence.GEOFENCE_TRANSITION_ENTER -> rule.triggerOnArrive
                Geofence.GEOFENCE_TRANSITION_EXIT -> !rule.triggerOnArrive
                else -> false
            }
            val ends = when (geofenceTransition) {
                Geofence.GEOFENCE_TRANSITION_ENTER -> !rule.triggerOnArrive
                Geofence.GEOFENCE_TRANSITION_EXIT -> rule.triggerOnArrive
                else -> false
            }

            if (fires) {
                fire(context, rule)
            } else if (ends && RulePriorityManager.getActiveLocationRuleId(context) == rule.id) {
                RulePriorityManager.clearActiveLocationRule(context)
                clearedActiveRule = true
                Log.d(TAG, "Rule '${rule.locationName}' no longer in effect")
            }
        }

        // With the location rule over, a time rule whose window is open may take over now
        // rather than at the next periodic check.
        if (clearedActiveRule && AppStore.loadTimeRules(context).any { it.isEnabled }) {
            TimeRuleScheduler.triggerImmediateCheck(context)
        }
    }

    private fun fire(context: Context, rule: LocationRule) {
        val existingIds = AppStore.loadAlbums(context).map { it.id }.toSet()
        if (rule.albumIds.none { it in existingIds }) {
            // Applying it would switch every album off and leave the slideshow empty.
            Log.w(TAG, "Rule '${rule.locationName}' has no existing albums, skipping")
            AppLogger.w("Location rule '${rule.locationName}' skipped: its albums were deleted")
            return
        }

        // Record that this rule is in effect even if priority stops it applying right now, so
        // it can take over once a higher-priority time rule's window closes.
        RulePriorityManager.markLocationRuleActive(context, rule.id)

        if (!RulePriorityManager.canLocationRuleApply(context)) {
            AppLogger.i("Location rule '${rule.locationName}' skipped - time rule has priority")
            return
        }

        Log.d(TAG, "Activating rule '${rule.locationName}'")
        activateAlbumsForRule(context, rule)
    }

    private fun activateAlbumsForRule(context: Context, rule: LocationRule) {
        // Activate only albums in this rule (read-modify-write under the store's lock)
        AppStore.updateAlbums(context) { albums ->
            // Re-check under the lock: never empty the slideshow for a rule with no albums left.
            if (albums.none { it.id in rule.albumIds }) albums
            else albums.map { album -> album.copy(isInSlideshow = rule.albumIds.contains(album.id)) }
        } ?: return

        // Notify the WallpaperService to reload albums
        MyWallpaperService.notifyAlbumsChanged(context)

        Log.d(TAG, "Activated ${rule.albumIds.size} albums for rule '${rule.locationName}'")
    }

    companion object {
        private const val TAG = "GeofenceReceiver"
    }
}
