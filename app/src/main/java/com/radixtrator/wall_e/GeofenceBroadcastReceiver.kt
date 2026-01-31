package com.radixtrator.wall_e

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingEvent
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.radixtrator.wall_e.data.Album
import com.radixtrator.wall_e.data.LocationRule

class GeofenceBroadcastReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val geofencingEvent = GeofencingEvent.fromIntent(intent) ?: return

        if (geofencingEvent.hasError()) {
            val errorMessage = GeofenceStatusCodes.getStatusCodeString(geofencingEvent.errorCode)
            Log.e(TAG, "Geofence error: $errorMessage")
            return
        }

        // Get the transition type
        val geofenceTransition = geofencingEvent.geofenceTransition

        // Get the geofences that were triggered
        val triggeringGeofences = geofencingEvent.triggeringGeofences ?: return

        Log.d(TAG, "Geofence transition: $geofenceTransition for ${triggeringGeofences.size} geofences")

        // Handle each triggered geofence
        triggeringGeofences.forEach { geofence ->
            val ruleId = geofence.requestId.toLongOrNull() ?: return@forEach
            
            // Load the location rule
            val sharedPrefs = context.getSharedPreferences("location_rules_prefs", Context.MODE_PRIVATE)
            val rulesJson = sharedPrefs.getString("location_rules", null) ?: return@forEach
            
            val gson = Gson()
            val type = object : TypeToken<List<LocationRule>>() {}.type
            val rules: List<LocationRule> = gson.fromJson(rulesJson, type)
            val rule = rules.find { it.id == ruleId } ?: return@forEach

            if (!rule.isEnabled) {
                Log.d(TAG, "Rule '${rule.locationName}' is disabled, skipping")
                return@forEach
            }

            // Check if this is the right transition for this rule
            val shouldTrigger = when (geofenceTransition) {
                Geofence.GEOFENCE_TRANSITION_ENTER -> rule.triggerOnArrive
                Geofence.GEOFENCE_TRANSITION_EXIT -> !rule.triggerOnArrive
                else -> false
            }

            if (shouldTrigger) {
                Log.d(TAG, "Activating rule '${rule.locationName}'")
                activateAlbumsForRule(context, rule)
                
                // Mark this location rule as active (for priority system)
                if (geofenceTransition == Geofence.GEOFENCE_TRANSITION_ENTER) {
                    RulePriorityManager.markLocationRuleActive(context, rule.id)
                }
            }
            
            // Clear active location rule when leaving a geofence (if it was the active one)
            if (geofenceTransition == Geofence.GEOFENCE_TRANSITION_EXIT) {
                val activeRuleId = RulePriorityManager.getActiveLocationRuleId(context)
                if (activeRuleId == rule.id) {
                    RulePriorityManager.clearActiveLocationRule(context)
                    Log.d(TAG, "Cleared active location rule on exit")
                }
            }
        }
    }

    private fun activateAlbumsForRule(context: Context, rule: LocationRule) {
        // Load all albums
        val albumsPrefs = context.getSharedPreferences("album_prefs", Context.MODE_PRIVATE)
        val albumsJson = albumsPrefs.getString("albums", null) ?: return
        
        val gson = Gson()
        val type = object : TypeToken<MutableList<Album>>() {}.type
        val allAlbums: MutableList<Album> = gson.fromJson(albumsJson, type)
        
        // Activate only albums in this rule
        val updatedAlbums = allAlbums.map { album ->
            album.copy(isInSlideshow = rule.albumIds.contains(album.id))
        }
        
        // Save updated albums
        val updatedJson = gson.toJson(updatedAlbums)
        albumsPrefs.edit().putString("albums", updatedJson).apply()
        
        // Notify the WallpaperService to reload albums
        MyWallpaperService.notifyAlbumsChanged(context)
        
        Log.d(TAG, "Activated ${rule.albumIds.size} albums for rule '${rule.locationName}'")
    }

    companion object {
        private const val TAG = "GeofenceReceiver"
    }
}
