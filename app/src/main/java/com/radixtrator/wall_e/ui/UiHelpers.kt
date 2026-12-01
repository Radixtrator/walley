package com.radixtrator.wall_e.ui

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.radixtrator.wall_e.AppLogger
import com.radixtrator.wall_e.MyWallpaperService
import com.radixtrator.wall_e.R

/**
 * Pads this view by the system bars and display cutout, on top of its own XML padding.
 * Needed on every edge-to-edge screen: from Android 15 (targetSdk 35+) the app always draws
 * under the status and navigation bars.
 */
fun View.applySystemBarPadding() {
    val start = paddingLeft
    val top = paddingTop
    val end = paddingRight
    val bottom = paddingBottom
    ViewCompat.setOnApplyWindowInsetsListener(this) { view, windowInsets ->
        val bars = windowInsets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        view.updatePadding(
            left = start + bars.left,
            top = top + bars.top,
            right = end + bars.right,
            bottom = bottom + bars.bottom
        )
        windowInsets
    }
}

/** Formats a time of day the way the user's clock does (12- or 24-hour, local style). */
fun Context.formatClock(hour: Int, minute: Int): String {
    val calendar = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, hour)
        set(java.util.Calendar.MINUTE, minute)
    }
    return android.text.format.DateFormat.getTimeFormat(this).format(calendar.time)
}

/** A geofence radius in the user's locale: "250 m" or "1.5 km". */
fun Context.formatRadius(meters: Float): String =
    if (meters >= 1000) getString(R.string.distance_kilometers, meters / 1000)
    else getString(R.string.distance_meters, meters.toInt())

/**
 * Opens the system live-wallpaper preview with Walley preselected. Some OEM builds ship
 * without that preview activity, so fall back to the plain picker list, then to a message.
 */
fun Context.openLiveWallpaperPicker() {
    val preview = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(
        WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
        ComponentName(this, MyWallpaperService::class.java)
    )
    try {
        startActivity(preview)
    } catch (e: Exception) {
        AppLogger.w("Live wallpaper preview unavailable: ${e.message}")
        try {
            startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
        } catch (e2: Exception) {
            AppLogger.e("No live wallpaper chooser available", e2)
            Toast.makeText(this, R.string.wallpaper_picker_unavailable, Toast.LENGTH_LONG).show()
        }
    }
}
