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

            // Chain the next backstop tick, if a wakeup can still accomplish anything. The
            // engine's duplicate-tick guard means this being slightly out of phase with the
            // alarm costs nothing.
            WallpaperScheduler.onBackstopFired(applicationContext)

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
        
        /** WorkManager will not honour a shorter one-off delay in any useful way. */
        val MIN_DELAY_MS = TimeUnit.MINUTES.toMillis(15)

        /**
         * Enqueues the backstop tick, timed off the shared switch deadline, and returns the
         * wall-clock time it is due. Only [WallpaperScheduler] should call this: it decides
         * whether a wakeup is worth having at all, and which [policy] fits.
         *
         * KEEP is for merely re-arming an existing countdown. Replacing unconditionally meant
         * every surface recreation pushed the backstop another 15 minutes out, so on a busy
         * device it never ran.
         */
        fun scheduleNext(context: Context, policy: ExistingWorkPolicy): Long {
            // Asking for less than the floor just burns wakeups. Short intervals are the
            // engine ticker's job.
            val delayMs = WallpaperScheduler.remainingMs(context).coerceAtLeast(MIN_DELAY_MS)

            val workRequest = OneTimeWorkRequestBuilder<WallpaperSwitchWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .addTag(WORK_NAME)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, policy, workRequest)

            val delayMinutes = delayMs / 1000 / 60
            Log.d(TAG, "Backstop ($policy) in ${delayMs}ms (${delayMinutes} min)")
            AppLogger.d("Backstop ($policy) in $delayMinutes min via WorkManager")
            return System.currentTimeMillis() + delayMs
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
