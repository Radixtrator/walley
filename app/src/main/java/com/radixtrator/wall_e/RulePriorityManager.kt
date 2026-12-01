package com.radixtrator.wall_e

import android.content.Context
import android.util.Log
import com.radixtrator.wall_e.data.AppStore
import com.radixtrator.wall_e.data.TimeRule

/**
 * Manages the priority between Location Rules and Time Rules.
 *
 * When both rule types are active, only the higher priority one will apply.
 * This prevents conflicts where both systems try to change albums simultaneously.
 *
 * A location rule counts as "active" from the transition that fired it until the opposite
 * transition of the same geofence (arrive-rule: until you leave; leave-rule: until you come
 * back), or until the rule is disabled or deleted. There is no time limit: staying somewhere
 * for hours must not let a lower-priority time rule take over.
 */
object RulePriorityManager {

    private const val TAG = "RulePriorityManager"
    private const val PREFS_NAME = "wallpaper_settings"
    private const val KEY_RULE_PRIORITY = "rule_priority"
    private const val KEY_ACTIVE_LOCATION_RULE_ID = "active_location_rule_id"
    // Written by older versions, which expired the active state after 30 minutes.
    private const val KEY_LOCATION_RULE_TIMESTAMP = "location_rule_timestamp"

    // Priority options
    const val PRIORITY_LOCATION_FIRST = 0
    const val PRIORITY_TIME_FIRST = 1

    /**
     * Get the current priority setting.
     * @return PRIORITY_LOCATION_FIRST or PRIORITY_TIME_FIRST
     */
    fun getPriority(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_RULE_PRIORITY, PRIORITY_LOCATION_FIRST) // Default: Location first
    }

    /**
     * Set the priority setting.
     */
    fun setPriority(context: Context, priority: Int) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_RULE_PRIORITY, priority).apply()
        Log.d(TAG, "Priority set to: ${if (priority == PRIORITY_LOCATION_FIRST) "Location First" else "Time First"}")
    }

    /** Marks [ruleId] as the location rule currently in effect. */
    fun markLocationRuleActive(context: Context, ruleId: Long) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putLong(KEY_ACTIVE_LOCATION_RULE_ID, ruleId)
            .remove(KEY_LOCATION_RULE_TIMESTAMP)
            .apply()
        Log.d(TAG, "Location rule $ruleId marked as active")
    }

    /**
     * Clear the active location rule (e.g., when leaving a geofence).
     */
    fun clearActiveLocationRule(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove(KEY_ACTIVE_LOCATION_RULE_ID)
            .remove(KEY_LOCATION_RULE_TIMESTAMP)
            .apply()
        Log.d(TAG, "Active location rule cleared")
    }

    /**
     * The ID of the location rule currently in effect, or -1 if none. A rule that has since
     * been disabled or deleted no longer counts (and the stale state is cleared).
     */
    fun getActiveLocationRuleId(context: Context): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ruleId = prefs.getLong(KEY_ACTIVE_LOCATION_RULE_ID, -1L)
        if (ruleId == -1L) return -1L

        val stillEnabled = AppStore.loadLocationRules(context).any { it.id == ruleId && it.isEnabled }
        if (!stillEnabled) {
            clearActiveLocationRule(context)
            return -1L
        }
        return ruleId
    }

    /** Check if a location rule is currently in effect. */
    fun isLocationRuleActive(context: Context): Boolean = getActiveLocationRuleId(context) != -1L

    /** The enabled time rule whose window is open right now, if any (first match wins). */
    fun activeTimeRule(context: Context): TimeRule? =
        AppStore.loadTimeRules(context).find { it.isEnabled && it.isActiveNow() }

    /**
     * Check if a time rule should be allowed to apply based on current priority settings.
     *
     * @return true if time rules can apply, false if they should be blocked
     */
    fun canTimeRuleApply(context: Context): Boolean {
        val priority = getPriority(context)

        return when (priority) {
            PRIORITY_TIME_FIRST -> {
                // Time rules always apply when they have priority
                Log.d(TAG, "Time rule can apply (Time First priority)")
                true
            }
            PRIORITY_LOCATION_FIRST -> {
                // Time rules only apply if no location rule is currently active
                val locationActive = isLocationRuleActive(context)
                if (locationActive) {
                    Log.d(TAG, "Time rule blocked - Location rule is active (Location First priority)")
                } else {
                    Log.d(TAG, "Time rule can apply - No active location rule")
                }
                !locationActive
            }
            else -> true
        }
    }

    /**
     * Check if a location rule should be allowed to change the albums right now. With "time
     * first", a location rule must not override a time rule whose window is currently open.
     *
     * @return true if location rules can apply, false if they should be blocked
     */
    fun canLocationRuleApply(context: Context): Boolean {
        if (getPriority(context) != PRIORITY_TIME_FIRST) return true
        val timeRule = activeTimeRule(context) ?: return true
        // A time rule whose albums were all deleted is skipped by the worker, so it can't block.
        val albumIds = AppStore.loadAlbums(context).map { it.id }.toSet()
        if (timeRule.albumIds.none { it in albumIds }) return true
        Log.d(TAG, "Location rule blocked - time rule '${timeRule.ruleName}' is active (Time First priority)")
        return false
    }
}
