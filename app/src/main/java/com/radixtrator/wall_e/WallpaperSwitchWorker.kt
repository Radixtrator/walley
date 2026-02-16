package com.radixtrator.wall_e

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Worker that triggers wallpaper switches at scheduled intervals.
 * Uses WorkManager for reliable scheduling that survives Doze mode and app restarts.
 */
class WallpaperSwitchWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "WallpaperSwitchWorker triggered (Doze-safe backup)")
            AppLogger.i("WorkManager backup tick — sending wallpaper switch broadcast")
            
            // Send broadcast to trigger wallpaper update
            val intent = Intent(MyWallpaperService.ACTION_UPDATE_WALLPAPER).apply {
                setPackage(applicationContext.packageName)
            }
            applicationContext.sendBroadcast(intent)
            
            // Ensure the foreground timer service is still running.
            // If the system killed it, this brings it back.
            WallpaperTimerService.start(applicationContext)
            
            // Schedule the next WorkManager backup tick
            scheduleNext(applicationContext)
            
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Error in WallpaperSwitchWorker", e)
            AppLogger.e("WallpaperSwitchWorker error: ${e.message}")
            Result.failure()
        }
    }

    companion object {
        private const val TAG = "WallpaperSwitchWorker"
        const val WORK_NAME = "wallpaper_switch_work"
        
        /**
         * Schedules the next wallpaper switch based on current settings.
         */
        fun scheduleNext(context: Context) {
            val prefs = context.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
            val intervalValue = prefs.getInt("interval_value", 5)
            val intervalUnit = prefs.getInt("interval_unit", 1) // 0=seconds, 1=minutes, 2=hours
            
            // Convert to milliseconds
            val intervalMs = when (intervalUnit) {
                0 -> intervalValue * 1000L // seconds
                1 -> intervalValue * 60 * 1000L // minutes
                2 -> intervalValue * 60 * 60 * 1000L // hours
                else -> 5 * 60 * 1000L // default 5 minutes
            }
            
            // WorkManager has a minimum interval of 15 minutes for PeriodicWork,
            // so we use OneTimeWorkRequest with chained scheduling for shorter intervals
            val workRequest = OneTimeWorkRequestBuilder<WallpaperSwitchWorker>()
                .setInitialDelay(intervalMs, TimeUnit.MILLISECONDS)
                .addTag(WORK_NAME)
                .build()
            
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.REPLACE, // Replace any existing scheduled work
                workRequest
            )
            
            val intervalMinutes = intervalMs / 1000 / 60
            Log.d(TAG, "Scheduled next wallpaper switch in ${intervalMs}ms (${intervalMinutes} min)")
            AppLogger.i("Scheduled next switch in $intervalMinutes min via WorkManager")
        }
        
        /**
         * Cancels any scheduled wallpaper switch.
         */
        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
            Log.d(TAG, "Cancelled wallpaper switch work")
        }
        
        /**
         * Checks if wallpaper switching is currently scheduled.
         */
        fun isScheduled(context: Context): Boolean {
            val workInfo = WorkManager.getInstance(context)
                .getWorkInfosForUniqueWork(WORK_NAME)
                .get()
            return workInfo.isNotEmpty() && workInfo.any { !it.state.isFinished }
        }
    }
}
