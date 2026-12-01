package com.radixtrator.wall_e

import android.app.Application
import android.util.Log
import com.google.android.material.color.DynamicColors

class WallEApplication : Application() {
    
    override fun onCreate() {
        super.onCreate()
        
        // Initialize logger first
        AppLogger.init(this)
        AppLogger.i("=== APP STARTED ===")
        
        // Set up global crash handler to log crashes
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                AppLogger.e("CRASH in ${thread.name}: ${throwable.message}")
                AppLogger.e("Stack: ${Log.getStackTraceString(throwable)}")
            } catch (e: Exception) {
                // Ignore
            }
            defaultHandler?.uncaughtException(thread, throwable)
        }
        
        // Apply dynamic colors (Material You) on Android 12+
        // This makes the app's colors adapt to the user's wallpaper/system theme
        DynamicColors.applyToActivitiesIfAvailable(this)

        // Keep the user's backup file current whenever albums, rules or settings change.
        AutoBackup.watchForChanges(this)
        
        AppLogger.i("App initialization complete")
    }
}
