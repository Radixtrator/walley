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
 * Backstop for the alarm-driven slideshow clock.
 *
 * Alarms can be dropped when the process is killed or the device reboots; WorkManager persists
 * its queue, so this re-fires the switch if the alarm never arrived. It deliberately does *not*
 * re-arm the alarm — doing so would push the next alarm back by a full interval on every tick,
 * and any interval longer than this worker's period would then never fire.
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

            // Chain the next backstop tick. The engine's duplicate-tick guard means this being
            // slightly out of phase with the alarm costs nothing.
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
         * Schedules the next backstop tick, timed off the shared switch deadline.
         *
         * [replaceExisting] must be false for merely re-arming an existing countdown. Replacing
         * unconditionally meant every surface recreation pushed the backstop another 15 minutes
         * out, so on a busy device it never ran.
         */
        fun scheduleNext(context: Context, replaceExisting: Boolean = true) {
            // WorkManager will not honour a delay below about 15 minutes anyway, so asking for
            // less just burns wakeups. Short intervals are the engine ticker's job.
            val delayMs = WallpaperScheduler.remainingMs(context)
                .coerceAtLeast(TimeUnit.MINUTES.toMillis(15))

            // WorkManager has a minimum interval of 15 minutes for PeriodicWork,
            // so we use OneTimeWorkRequest with chained scheduling for shorter intervals
            val workRequest = OneTimeWorkRequestBuilder<WallpaperSwitchWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .addTag(WORK_NAME)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                if (replaceExisting) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                workRequest
            )

            val delayMinutes = delayMs / 1000 / 60
            Log.d(TAG, "Scheduled next wallpaper switch in ${delayMs}ms (${delayMinutes} min)")
            AppLogger.i("Scheduled next switch in $delayMinutes min via WorkManager")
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
