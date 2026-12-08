package com.radixtrator.wall_e

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.util.Log
import com.radixtrator.wall_e.data.AppStore
import com.radixtrator.wall_e.data.LocationRule

/** Receives the system's proximity alerts registered by [GeofenceManager], one per rule. */
class GeofenceBroadcastReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // Anything else (e.g. a Play services geofence left over from an older version) lacks
        // the entering flag and the rule id, and is ignored.
        if (intent.action != ACTION_PROXIMITY ||
            !intent.hasExtra(LocationManager.KEY_PROXIMITY_ENTERING)
        ) return
        val ruleId = intent.data?.lastPathSegment?.toLongOrNull() ?: return
        val entering = intent.getBooleanExtra(LocationManager.KEY_PROXIMITY_ENTERING, false)
        Log.d(TAG, "Proximity alert: rule $ruleId, entering=$entering")

        val rule = AppStore.loadLocationRules(context).find { it.id == ruleId } ?: return
        if (!rule.isEnabled) {
            Log.d(TAG, "Rule '${rule.locationName}' is disabled, skipping")
            return
        }

        // An arrive-rule fires on entering and ends on leaving; a leave-rule is the other way.
        val fires = entering == rule.triggerOnArrive
        val activeId = RulePriorityManager.getActiveLocationRuleId(context)

        if (fires) {
            // Re-adding an alert (after a reboot, say) reports "entering" again for wherever the
            // phone already is; a rule already in effect is left alone rather than re-applied.
            if (activeId == rule.id) {
                Log.d(TAG, "Rule '${rule.locationName}' already in effect")
                return
            }
            fire(context, rule)
        } else if (activeId == rule.id) {
            RulePriorityManager.clearActiveLocationRule(context)
            Log.d(TAG, "Rule '${rule.locationName}' no longer in effect")
            // With the location rule over, a time rule whose window is open may take over now
            // rather than at the next periodic check.
            if (AppStore.loadTimeRules(context).any { it.isEnabled }) {
                TimeRuleScheduler.triggerImmediateCheck(context)
            }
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
        const val ACTION_PROXIMITY = "com.radixtrator.wall_e.LOCATION_RULE_PROXIMITY"
    }
}
