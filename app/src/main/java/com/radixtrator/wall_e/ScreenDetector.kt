package com.radixtrator.wall_e

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.view.Display
import com.radixtrator.wall_e.data.ScreenKind

/**
 * Works out whether a wallpaper engine is drawing on a foldable's main (inner) screen or its
 * cover screen.
 *
 * Foldables differ in how they expose their panels. Some (Galaxy Fold, Pixel Fold) drive both
 * panels as the same logical display and just change its size; others put the cover panel on a
 * separate display. What every foldable has in common is that the cover screen is the smaller
 * one. So the detector remembers the largest built-in screen it has seen and calls anything
 * clearly smaller a cover screen. On an ordinary phone the size never changes, so everything is
 * the main screen.
 */
object ScreenDetector {

    private const val PREFS = "screen_info"
    private const val KEY_LARGEST_AREA = "largest_area_dp"
    private const val KEY_SMALLEST_AREA = "smallest_area_dp"

    /** A screen at least this much smaller than the largest seen counts as a cover screen. */
    private const val COVER_RATIO = 0.8f

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Physical size in dp², the same in portrait and landscape. */
    private fun areaDp(widthPx: Int, heightPx: Int, density: Float): Float =
        (widthPx / density) * (heightPx / density)

    fun classify(context: Context, displayId: Int, widthPx: Int, heightPx: Int, density: Float): ScreenKind {
        if (widthPx <= 0 || heightPx <= 0 || density <= 0f) return ScreenKind.MAIN
        val area = areaDp(widthPx, heightPx, density)
        val prefs = prefs(context)
        var largest = prefs.getFloat(KEY_LARGEST_AREA, 0f)

        if (displayId == Display.DEFAULT_DISPLAY) {
            // Learn the built-in screen sizes. External displays are left out on purpose: a
            // large monitor must not turn the phone's own screen into a "cover" screen.
            val smallest = prefs.getFloat(KEY_SMALLEST_AREA, Float.MAX_VALUE)
            if (area > largest || area < smallest) {
                largest = maxOf(largest, area)
                prefs.edit()
                    .putFloat(KEY_LARGEST_AREA, largest)
                    .putFloat(KEY_SMALLEST_AREA, minOf(smallest, area))
                    .apply()
            }
        }

        return kindFor(area, largest)
    }

    private fun kindFor(area: Float, largest: Float): ScreenKind =
        if (largest > 0f && area < largest * COVER_RATIO) ScreenKind.COVER else ScreenKind.MAIN

    /**
     * Which kind of screen [activity] is showing on right now, for UI that should match it.
     *
     * Only reads the sizes the wallpaper engines learned; an app window must not teach them,
     * since it can be smaller than the screen. Measured from the largest window the display
     * allows, so split-screen on the main screen still counts as the main screen.
     */
    fun currentKind(activity: Activity): ScreenKind {
        val density = activity.resources.displayMetrics.density
        val (widthPx, heightPx) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = activity.windowManager.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = activity.resources.displayMetrics
            metrics.widthPixels to metrics.heightPixels
        }
        if (widthPx <= 0 || heightPx <= 0 || density <= 0f) return ScreenKind.MAIN
        return kindFor(areaDp(widthPx, heightPx, density), prefs(activity).getFloat(KEY_LARGEST_AREA, 0f))
    }

    /**
     * Whether this device has a cover screen worth offering the choice for: it reports a hinge
     * sensor, or the wallpaper has already been seen on two clearly different screen sizes.
     */
    fun isFoldable(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)
        ) return true
        val prefs = prefs(context)
        val largest = prefs.getFloat(KEY_LARGEST_AREA, 0f)
        val smallest = prefs.getFloat(KEY_SMALLEST_AREA, Float.MAX_VALUE)
        return largest > 0f && smallest < largest * COVER_RATIO
    }
}
