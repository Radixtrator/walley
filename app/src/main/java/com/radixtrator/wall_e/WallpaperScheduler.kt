package com.radixtrator.wall_e

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.work.ExistingWorkPolicy

/**
 * Drives the slideshow clock.
 *
 * A wallpaper only has to be right *when somebody is looking at it*, which is a much weaker
 * requirement than firing on time, and the whole design leans on that:
 *
 * - **On screen**, the engine ticks itself with a `Handler`. That is exact, costs nothing extra
 *   because the wallpaper is already running, and is what makes sub-minute intervals work.
 * - **Off screen**, nothing is scheduled at all. No alarms, no wakeups, no image decoding for a
 *   picture nobody can see. The engine catches up the moment it becomes visible again, so a
 *   switch that was "due" at 3am simply happens as the user unlocks the phone — from their side
 *   indistinguishable from having happened on time.
 *
 * The alarm therefore exists only as a safety net for a stalled `Handler` while the screen is on,
 * where the device is awake anyway. That also makes exact alarms pointless here: everything they
 * would improve is either already exact or invisible.
 */
object WallpaperScheduler {

    private const val TAG = "WallpaperScheduler"
    private const val REQUEST_CODE = 4201
    private const val PREFS_NAME = "wallpaper_settings"

    /**
     * Wall-clock time the next switch is due.
     *
     * The countdown lives here rather than in whichever timer happens to be running, because all
     * three timing sources (the alarm, the WorkManager backstop, and the engine's own Handler)
     * are torn down and rebuilt by routine events — a surface recreation, the wallpaper becoming
     * visible, an album reload. Each of those used to re-arm from "now", so with an interval of
     * more than a minute or two the countdown was reset far more often than it could elapse and
     * the slideshow simply never advanced.
     */
    private const val KEY_NEXT_SWITCH_AT = "next_switch_at"

    /** Below this, Doze coalescing makes alarms useless, so only the visible engine ticks. */
    private const val MIN_ALARM_INTERVAL_MS = 60_000L

    /** Shortest [postpone]; keeps a failing slideshow from spinning. */
    private const val MIN_RETRY_MS = 5_000L

    /**
     * Arms the schedule for whatever is left of the current countdown.
     *
     * Safe to call repeatedly: a switch that is already pending keeps its original due time.
     */
    fun start(context: Context) {
        val remainingMs = remainingMs(context)
        if (!isWorthScheduling(context)) {
            standDown(context)
            return
        }
        armAlarm(context, remainingMs)
        // WorkManager is the belt-and-braces path: it survives process death and reboots in a
        // way alarms alone do not. Never replaced here, so re-arming does not push it out.
        armBackstop(context, replace = false)
        AppLogger.d("WallpaperScheduler: armed, next switch in ${remainingMs}ms")
    }

    /**
     * Resets the countdown to a full interval from now.
     *
     * For the cases where a fresh countdown is what the user expects: they changed the interval,
     * skipped by hand, or a rule swapped the album set out from under the slideshow.
     */
    fun restart(context: Context) {
        rearmIn(context, readIntervalMs(context))
        AppLogger.d("WallpaperScheduler: restarted")
    }

    /**
     * Moves the deadline [delayMs] from now, for an attempt that failed and should not be
     * retried immediately. Like [restart], but with a caller-chosen delay.
     */
    fun postpone(context: Context, delayMs: Long) {
        rearmIn(context, delayMs.coerceAtLeast(MIN_RETRY_MS))
        AppLogger.d("WallpaperScheduler: postponed by ${delayMs}ms")
    }

    private fun rearmIn(context: Context, delayMs: Long) {
        setDeadline(context, System.currentTimeMillis() + delayMs)
        if (!isWorthScheduling(context)) {
            standDown(context)
            return
        }
        armAlarm(context, delayMs)
        // Only worth pushing the backstop out when it would otherwise fire early. Below the
        // WorkManager floor it fires at 15 minutes regardless, so a pending one is left alone
        // rather than rewritten into WorkManager's database on every short-interval tick.
        armBackstop(context, replace = delayMs >= WallpaperSwitchWorker.MIN_DELAY_MS)
    }

    fun stop(context: Context) {
        standDown(context)
        prefs(context).edit().remove(KEY_NEXT_SWITCH_AT).apply()
        AppLogger.d("WallpaperScheduler: stopped")
    }

    /**
     * Whether a background wakeup can actually accomplish anything right now.
     *
     * If the wallpaper is not on a screen, a tick would decode an image nobody sees and then be
     * thrown away, so we schedule nothing and let `catchUpIfOverdue` settle up on the next
     * visibility change. This is what keeps an overnight idle at zero wakeups even when the user
     * has picked a thirty-second interval.
     */
    private fun isWorthScheduling(context: Context): Boolean {
        val screenOn = context.getSystemService(PowerManager::class.java)?.isInteractive ?: true
        return screenOn && MyWallpaperService.hasEngineOnScreen()
    }

    /** Releases both background timers without forgetting where the countdown had got to. */
    private fun standDown(context: Context) {
        cancelAlarm(context)
        // Skip the WorkManager round trip when we know nothing is pending — standDown runs on
        // every visibility change. Unknown (fresh process) still cancels.
        if (backstopDueAt != 0L) {
            WallpaperSwitchWorker.cancel(context)
            backstopDueAt = 0L
            backstopForDeadline = 0L
        }
    }

    /**
     * Wall-clock time the backstop worker this process enqueued is due: -1 when unknown (a fresh
     * process may have inherited one from WorkManager), 0 when we know there is none.
     */
    @Volatile private var backstopDueAt = -1L

    /** The deadline the backstop was last replaced for, so the same deadline is not re-sent. */
    @Volatile private var backstopForDeadline = 0L

    /**
     * Makes sure a backstop worker is pending, touching WorkManager only when something changed.
     *
     * [replace] pushes an existing worker out to the current deadline; otherwise a worker that
     * is still pending is kept as it is.
     */
    private fun armBackstop(context: Context, replace: Boolean) {
        val now = System.currentTimeMillis()
        val deadline = prefs(context).getLong(KEY_NEXT_SWITCH_AT, 0L)
        if (replace) {
            if (deadline == backstopForDeadline && backstopDueAt > now) return
            backstopDueAt = WallpaperSwitchWorker.scheduleNext(context, ExistingWorkPolicy.REPLACE)
            backstopForDeadline = deadline
        } else {
            if (backstopDueAt > now) return
            backstopDueAt = WallpaperSwitchWorker.scheduleNext(context, ExistingWorkPolicy.KEEP)
        }
    }

    /**
     * Called by [WallpaperSwitchWorker] once it has fired, to chain the next backstop — but only
     * if a wakeup could still accomplish anything, exactly as for every other timing source.
     */
    fun onBackstopFired(context: Context) {
        backstopDueAt = 0L
        backstopForDeadline = 0L
        if (!isWorthScheduling(context)) return
        // The firing worker is still RUNNING, which KEEP would treat as pending and drop the
        // new request; appending queues the next one behind it instead.
        backstopDueAt = WallpaperSwitchWorker.scheduleNext(context, ExistingWorkPolicy.APPEND_OR_REPLACE)
    }

    /** Called after each tick to queue the following one. */
    fun scheduleNext(context: Context) {
        restart(context)
    }

    /**
     * Milliseconds until the next switch falls due, seeding a deadline if there is not one yet.
     *
     * Also pulls in a deadline that is further out than a whole interval, which is what a
     * shortened interval or a clock change leaves behind.
     */
    fun remainingMs(context: Context): Long {
        val intervalMs = readIntervalMs(context)
        val now = System.currentTimeMillis()
        var deadline = prefs(context).getLong(KEY_NEXT_SWITCH_AT, 0L)

        if (deadline <= 0L || deadline > now + intervalMs) {
            deadline = now + intervalMs
            setDeadline(context, deadline)
        }

        return (deadline - now).coerceAtLeast(0L)
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun setDeadline(context: Context, atMs: Long) {
        prefs(context).edit().putLong(KEY_NEXT_SWITCH_AT, atMs).apply()
    }

    private fun armAlarm(context: Context, delayMs: Long) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return

        // The floor applies to the alarm only, never to the deadline: sub-minute intervals are
        // the visible engine ticker's job.
        val triggerAt = SystemClock.elapsedRealtime() +
            delayMs.coerceAtLeast(MIN_ALARM_INTERVAL_MS)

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
