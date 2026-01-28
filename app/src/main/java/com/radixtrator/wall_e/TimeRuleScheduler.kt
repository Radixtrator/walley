package com.radixtrator.wall_e

import android.content.Context
import android.util.Log
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Schedules the TimeRuleWorker to run periodically and check time-based rules.
 */
object TimeRuleScheduler {
    
    private const val TAG = "TimeRuleScheduler"
    
    /**
     * Schedules the time rule check to run every 15 minutes.
     * Uses KEEP policy to avoid rescheduling if already running.
     */
    fun schedulePeriodicCheck(context: Context) {
        val workRequest = PeriodicWorkRequestBuilder<TimeRuleWorker>(
            15, TimeUnit.MINUTES
        ).build()
        
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            TimeRuleWorker.WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            workRequest
        )
        
        Log.d(TAG, "Time rule periodic check scheduled (every 15 minutes)")
    }
    
    /**
     * Cancels the periodic time rule check.
     */
    fun cancelPeriodicCheck(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(TimeRuleWorker.WORK_NAME)
        Log.d(TAG, "Time rule periodic check cancelled")
    }
    
    /**
     * Triggers an immediate check of time rules.
     * Useful when a rule is added/edited to apply it immediately if active.
     */
    fun triggerImmediateCheck(context: Context) {
        val workRequest = androidx.work.OneTimeWorkRequestBuilder<TimeRuleWorker>().build()
        WorkManager.getInstance(context).enqueue(workRequest)
        Log.d(TAG, "Immediate time rule check triggered")
    }
}
