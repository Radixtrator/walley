package com.radixtrator.wall_e

import android.content.Context
import android.util.Log

/**
 * Manages the priority between Location Rules and Time Rules.
 * 
 * When both rule types are active, only the higher priority one will apply.
 * This prevents conflicts where both systems try to change albums simultaneously.
 */
object RulePriorityManager {
    
    private const val TAG = "RulePriorityManager"
    private const val PREFS_NAME = "wallpaper_settings"
    private const val KEY_RULE_PRIORITY = "rule_priority"
    private const val KEY_ACTIVE_LOCATION_RULE_ID = "active_location_rule_id"
    private const val KEY_LOCATION_RULE_TIMESTAMP = "location_rule_timestamp"
    
    // Priority options
    const val PRIORITY_LOCATION_FIRST = 0
    const val PRIORITY_TIME_FIRST = 1
    
    // How long a location rule stays "active" after triggering (30 minutes)
    // This prevents time rules from immediately overriding when you arrive somewhere
    private const val LOCATION_RULE_ACTIVE_DURATION_MS = 30 * 60 * 1000L
    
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
    
    /**
     * Mark that a location rule was just triggered.
     * This is used to prevent time rules from immediately overriding.
     */
    fun markLocationRuleActive(context: Context, ruleId: Long) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putLong(KEY_ACTIVE_LOCATION_RULE_ID, ruleId)
            .putLong(KEY_LOCATION_RULE_TIMESTAMP, System.currentTimeMillis())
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
     * Check if a location rule is currently active (recently triggered).
     */
    fun isLocationRuleActive(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ruleId = prefs.getLong(KEY_ACTIVE_LOCATION_RULE_ID, -1L)
        val timestamp = prefs.getLong(KEY_LOCATION_RULE_TIMESTAMP, 0L)
        
        if (ruleId == -1L) return false
        
        // Check if the location rule is still within its active window
        val elapsed = System.currentTimeMillis() - timestamp
        val isActive = elapsed < LOCATION_RULE_ACTIVE_DURATION_MS
        
        if (!isActive) {
            // Clear stale location rule
            clearActiveLocationRule(context)
        }
        
        return isActive
    }
    
    /**
     * Get the ID of the currently active location rule, or -1 if none.
     */
    fun getActiveLocationRuleId(context: Context): Long {
        if (!isLocationRuleActive(context)) return -1L
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_ACTIVE_LOCATION_RULE_ID, -1L)
    }
    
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
     * Check if a location rule should be allowed to apply based on current priority settings.
     * Location rules generally always apply when triggered (they're event-based).
     * 
     * @return true if location rules can apply, false if they should be blocked
     */
    fun canLocationRuleApply(context: Context): Boolean {
        val priority = getPriority(context)
        
        // Location rules are event-driven (geofence triggers), so they typically
        // should always apply when triggered, regardless of priority.
        // The priority mainly controls whether TIME rules can override them.
        Log.d(TAG, "Location rule can apply (priority: ${if (priority == PRIORITY_LOCATION_FIRST) "Location First" else "Time First"})")
        return true
    }
}
