package com.radixtrator.wall_e

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Receives each slideshow alarm, tells the wallpaper engine to advance, and arms the next alarm.
 *
 * Re-arming here rather than using a repeating alarm keeps the interval honest when the user
 * changes it, and lets the schedule survive the OS dropping a single alarm.
 */
class WallpaperAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_TICK) return

        Log.d(TAG, "Alarm tick — advancing wallpaper")
        AppLogger.i("Alarm tick")

        val updateIntent = Intent(MyWallpaperService.ACTION_UPDATE_WALLPAPER).apply {
            setPackage(context.packageName)
        }
        context.sendBroadcast(updateIntent)

        WallpaperScheduler.scheduleNext(context)
    }

    companion object {
        private const val TAG = "WallpaperAlarmReceiver"
        const val ACTION_TICK = "com.radixtrator.wall_e.WALLPAPER_TICK"
    }
}
