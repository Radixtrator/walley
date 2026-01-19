package com.radixtrator.wall_e

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

object AlbumCleanupScheduler {
    
    fun schedulePeriodicCleanup(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true) // Only run when battery is not low
            .build()
        
        val cleanupRequest = PeriodicWorkRequestBuilder<AlbumCleanupWorker>(
            12, TimeUnit.HOURS // Run every 12 hours
        )
            .setConstraints(constraints)
            .build()
        
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            AlbumCleanupWorker.WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP, // Keep existing if already scheduled
            cleanupRequest
        )
    }
    
    fun cancelPeriodicCleanup(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(AlbumCleanupWorker.WORK_NAME)
    }
}
