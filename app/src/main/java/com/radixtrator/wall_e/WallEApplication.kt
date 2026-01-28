package com.radixtrator.wall_e

import android.app.Application
import com.google.android.material.color.DynamicColors

class WallEApplication : Application() {
    
    override fun onCreate() {
        super.onCreate()
        
        // Initialize premium manager
        PremiumManager.init(this)
        
        // Apply dynamic colors (Material You) on Android 12+
        // This makes the app's colors adapt to the user's wallpaper/system theme
        DynamicColors.applyToActivitiesIfAvailable(this)
    }
}
