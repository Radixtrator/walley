package com.radixtrator.wall_e

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Log.d("BootReceiver", "Received action: ${intent.action}")
        
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            // Restart the wallpaper timer service after boot
            val settingsPrefs = context.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
            val albumPrefs = context.getSharedPreferences("album_prefs", Context.MODE_PRIVATE)
            val hasAlbums = albumPrefs.getString("albums", null) != null
            
            if (hasAlbums) {
                Log.d("BootReceiver", "Restarting wallpaper timer service after boot")
                WallpaperTimerService.start(context)
            }
            
            // Check if there are any enabled location rules
            val sharedPrefs = context.getSharedPreferences("location_rules_prefs", Context.MODE_PRIVATE)
            val rulesJson = sharedPrefs.getString("location_rules", null)
            
            if (rulesJson != null) {
                // Parse rules to check if any are enabled
                val gson = com.google.gson.Gson()
                val type = object : com.google.gson.reflect.TypeToken<List<com.radixtrator.wall_e.data.LocationRule>>() {}.type
                val rules: List<com.radixtrator.wall_e.data.LocationRule> = gson.fromJson(rulesJson, type)
                
                // Set up geofences if any rule is enabled
                if (rules.any { it.isEnabled }) {
                    Log.d("BootReceiver", "Setting up geofences after boot (${rules.count { it.isEnabled }} enabled rules)")
                    val geofenceManager = GeofenceManager(context)
                    geofenceManager.setupGeofences(rules)
                } else {
                    Log.d("BootReceiver", "No enabled location rules found")
                }
            } else {
                Log.d("BootReceiver", "No location rules configured")
            }
        }
    }
}
