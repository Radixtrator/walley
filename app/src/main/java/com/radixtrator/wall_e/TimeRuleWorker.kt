package com.radixtrator.wall_e

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.radixtrator.wall_e.data.Album
import com.radixtrator.wall_e.data.TimeRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Worker that checks time-based rules and activates the appropriate albums.
 * Runs periodically (every 15 minutes) to check if any time rules should be applied.
 */
class TimeRuleWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "TimeRuleWorker running...")
            
            // Check if time rules are allowed to apply based on priority settings
            if (!RulePriorityManager.canTimeRuleApply(applicationContext)) {
                Log.d(TAG, "Time rule blocked by priority settings (location rule active)")
                AppLogger.i("Time rule skipped - location rule has priority")
                return@withContext Result.success()
            }
            
            val timeRulesPrefs = applicationContext.getSharedPreferences("time_rules_prefs", Context.MODE_PRIVATE)
            val albumsPrefs = applicationContext.getSharedPreferences("album_prefs", Context.MODE_PRIVATE)
            val settingsPrefs = applicationContext.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
            val gson = Gson()
            
            // Load time rules
            val rulesJson = timeRulesPrefs.getString("time_rules", null)
            if (rulesJson == null) {
                Log.d(TAG, "No time rules configured")
                return@withContext Result.success()
            }
            
            val rulesType = object : TypeToken<List<TimeRule>>() {}.type
            val rules: List<TimeRule> = gson.fromJson(rulesJson, rulesType)
            
            // Find the currently active rule (first match wins)
            val activeRule = rules.find { it.isEnabled && it.isActiveNow() }
            
            // Get the last applied rule ID to avoid reapplying the same rule
            val lastAppliedRuleId = settingsPrefs.getLong("last_time_rule_id", -1L)
            
            if (activeRule != null) {
                Log.d(TAG, "Active time rule found: ${activeRule.ruleName}")

                // Decide on the album state itself rather than on a remembered rule id. If the
                // first application never reached the wallpaper, or something else re-activated
                // an album since, the rule has to be able to put things back.
                val applied = applyTimeRule(activeRule, albumsPrefs, gson)

                if (activeRule.id != lastAppliedRuleId) {
                    settingsPrefs.edit()
                        .putLong("last_time_rule_id", activeRule.id)
                        .apply()
                }

                if (applied) {
                    AppLogger.i("Time rule applied: ${activeRule.ruleName}")
                } else {
                    Log.d(TAG, "Albums already match rule, nothing to do")
                }
            } else {
                Log.d(TAG, "No active time rule at this time")
                // Clear the last applied rule if no rule is active
                if (lastAppliedRuleId != -1L) {
                    settingsPrefs.edit()
                        .putLong("last_time_rule_id", -1L)
                        .apply()
                }
            }
            
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Error in TimeRuleWorker", e)
            AppLogger.e("TimeRuleWorker error: ${e.message}")
            Result.failure()
        }
    }
    
    /** @return true if the stored album selection had to change. */
    private fun applyTimeRule(
        rule: TimeRule,
        albumsPrefs: android.content.SharedPreferences,
        gson: Gson
    ): Boolean {
        // Load all albums
        val albumsJson = albumsPrefs.getString("albums", null) ?: return false

        val albumsType = object : TypeToken<MutableList<Album>>() {}.type
        val allAlbums: MutableList<Album> = gson.fromJson(albumsJson, albumsType)

        // Activate only albums in this rule
        val updatedAlbums = allAlbums.map { album ->
            album.copy(isInSlideshow = rule.albumIds.contains(album.id))
        }

        if (updatedAlbums == allAlbums) return false

        // Save updated albums
        val updatedJson = gson.toJson(updatedAlbums)
        albumsPrefs.edit().putString("albums", updatedJson).apply()

        // Notify the WallpaperService to reload albums
        MyWallpaperService.notifyAlbumsChanged(applicationContext)

        Log.d(TAG, "Activated ${rule.albumIds.size} albums for rule '${rule.ruleName}'")
        return true
    }

    companion object {
        private const val TAG = "TimeRuleWorker"
        const val WORK_NAME = "time_rule_check_work"
    }
}
