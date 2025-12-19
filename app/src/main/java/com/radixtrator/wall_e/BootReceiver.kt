package com.radixtrator.wall_e

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            // Check if there are any enabled location rules
            val sharedPrefs = context.getSharedPreferences("location_rules_prefs", Context.MODE_PRIVATE)
            val rulesJson = sharedPrefs.getString("location_rules", null)
            
            if (rulesJson != null) {
                // Parse rules to check if any are enabled
                val gson = com.google.gson.Gson()
                val type = object : com.google.gson.reflect.TypeToken<List<com.radixtrator.wall_e.data.LocationRule>>() {}.type
                val rules: List<com.radixtrator.wall_e.data.LocationRule> = gson.fromJson(rulesJson, type)
                
                // Start service if any rule is enabled
                if (rules.any { it.isEnabled }) {
                    val serviceIntent = Intent(context, LocationRuleService::class.java)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(serviceIntent)
                    } else {
                        context.startService(serviceIntent)
                    }
                }
            }
        }
    }
}
