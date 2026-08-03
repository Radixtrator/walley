package com.radixtrator.wall_e

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log

/**
 * Drives the slideshow clock.
 *
 * This replaces the old foreground service. A wallpaper slideshow does not qualify for any
 * Play-approved foregroundServiceType, and it does not need one: while the wallpaper is actually
 * visible the engine ticks itself with a Handler, and this scheduler only has to cover the
 * screen-off case.
 *
 * It uses *inexact* alarms deliberately. Exact alarms would need SCHEDULE_EXACT_ALARM, which Play
 * only grants to alarm and calendar apps, and a wallpaper arriving a few minutes late is not a
 * problem worth that permission. Each alarm re-arms the next one so intervals below the
 * 15-minute WorkManager floor still work while the device is awake.
 */
object WallpaperScheduler {

    private const val TAG = "WallpaperScheduler"
    private const val REQUEST_CODE = 4201

    /** Below this, Doze coalescing makes alarms useless, so only the visible engine ticks. */
    private const val MIN_ALARM_INTERVAL_MS = 60_000L

    fun start(context: Context) {
        val intervalMs = readIntervalMs(context)
        schedule(context, intervalMs)
        // WorkManager is the belt-and-braces path: it survives process death and reboots in a
        // way alarms alone do not.
        WallpaperSwitchWorker.scheduleNext(context)
        AppLogger.d("WallpaperScheduler: started, interval=${intervalMs}ms")
    }

    fun restart(context: Context) {
        cancelAlarm(context)
        start(context)
        AppLogger.d("WallpaperScheduler: restarted")
    }

    fun stop(context: Context) {
        cancelAlarm(context)
        WallpaperSwitchWorker.cancel(context)
        AppLogger.d("WallpaperScheduler: stopped")
    }

    /** Called by [WallpaperAlarmReceiver] after each tick to queue the following one. */
    fun scheduleNext(context: Context) {
        schedule(context, readIntervalMs(context))
    }

    private fun schedule(context: Context, intervalMs: Long) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val triggerAt = SystemClock.elapsedRealtime() +
            intervalMs.coerceAtLeast(MIN_ALARM_INTERVAL_MS)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                // Inexact but Doze-aware: fires in the maintenance window rather than never.
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAt,
                    pendingIntent(context)
                )
            } else {
                alarmManager.set(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAt,
                    pendingIntent(context)
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to schedule wallpaper alarm", e)
            AppLogger.e("WallpaperScheduler schedule failed: ${e.message}")
        }
    }

    private fun cancelAlarm(context: Context) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        alarmManager.cancel(pendingIntent(context))
    }

    private fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, WallpaperAlarmReceiver::class.java).apply {
            action = WallpaperAlarmReceiver.ACTION_TICK
        }
        return PendingIntent.getBroadcast(
            context.applicationContext,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** Reads the user's configured interval. Shared with the engine's own visible-state timer. */
    fun readIntervalMs(context: Context): Long {
        val prefs = context.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
        val value = prefs.getInt("interval_value", 5)
        val unit = prefs.getInt("interval_unit", 1) // 0=seconds, 1=minutes, 2=hours

        val millis = when (unit) {
            0 -> value * 1_000L
            1 -> value * 60 * 1_000L
            2 -> value * 60 * 60 * 1_000L
            else -> 5 * 60 * 1_000L
        }
        // A zero or negative interval would spin the engine, so clamp to something sane.
        return millis.coerceAtLeast(5_000L)
    }
}
