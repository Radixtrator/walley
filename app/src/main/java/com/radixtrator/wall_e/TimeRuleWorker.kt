package com.radixtrator.wall_e

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.radixtrator.wall_e.data.AppStore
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
            
            val settingsPrefs = applicationContext.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)

            val rules = AppStore.loadTimeRules(applicationContext)
            if (rules.isEmpty()) {
                Log.d(TAG, "No time rules configured")
                return@withContext Result.success()
            }
            
            // Find the currently active rule (first match wins). A rule whose albums were all
            // deleted is skipped: applying it would switch every album off.
            val existingIds = AppStore.loadAlbums(applicationContext).map { it.id }.toSet()
            val activeRule = rules.find {
                it.isEnabled && it.isActiveNow() && it.albumIds.any { id -> id in existingIds }
            }
            
            // Get the last applied rule ID to avoid reapplying the same rule
            val lastAppliedRuleId = settingsPrefs.getLong("last_time_rule_id", -1L)
            
            if (activeRule != null) {
                Log.d(TAG, "Active time rule found: ${activeRule.ruleName}")

                // Decide on the album state itself rather than on a remembered rule id. If the
                // first application never reached the wallpaper, or something else re-activated
                // an album since, the rule has to be able to put things back.
                val applied = applyTimeRule(activeRule)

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
                    // A time rule just ended. If a location rule is still in effect (it was held
                    // back by "time first"), hand the slideshow back to it.
                    reapplyActiveLocationRule()
                }
            }
            
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Error in TimeRuleWorker", e)
            AppLogger.e("TimeRuleWorker error: ${e.message}")
            Result.failure()
        }
    }
    
    private fun reapplyActiveLocationRule() {
        val ruleId = RulePriorityManager.getActiveLocationRuleId(applicationContext)
        if (ruleId == -1L) return
        val rule = AppStore.loadLocationRules(applicationContext).find { it.id == ruleId } ?: return
        if (activateAlbums(rule.albumIds)) {
            AppLogger.i("Location rule '${rule.locationName}' resumed after time rule ended")
        }
    }

    /** @return true if the stored album selection had to change. */
    private fun applyTimeRule(rule: TimeRule): Boolean {
        val changed = activateAlbums(rule.albumIds)
        if (changed) Log.d(TAG, "Activated ${rule.albumIds.size} albums for rule '${rule.ruleName}'")
        return changed
    }

    /**
     * Puts exactly [albumIds] in the slideshow. Does nothing if none of them exist any more.
     * @return true if the stored album selection had to change.
     */
    private fun activateAlbums(albumIds: List<Long>): Boolean {
        // Read-modify-write under the store's lock
        var changed = false
        AppStore.updateAlbums(applicationContext) { albums ->
            if (albums.none { it.id in albumIds }) return@updateAlbums albums
            val updated = albums.map { album ->
                album.copy(isInSlideshow = albumIds.contains(album.id))
            }
            changed = updated != albums
            updated
        } ?: return false

        if (!changed) return false

        // Notify the WallpaperService to reload albums
        MyWallpaperService.notifyAlbumsChanged(applicationContext)
        return true
    }

    companion object {
        private const val TAG = "TimeRuleWorker"
        const val WORK_NAME = "time_rule_check_work"
    }
}
