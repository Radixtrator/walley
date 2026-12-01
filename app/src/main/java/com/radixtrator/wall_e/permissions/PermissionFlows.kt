package com.radixtrator.wall_e.permissions

import android.Manifest
import android.app.Activity
import android.content.Context
import androidx.activity.result.ActivityResultCaller
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.radixtrator.wall_e.R
import com.radixtrator.wall_e.permissions.PermissionsManager.AppPermission

/**
 * Asks for notification access, which the app only needs so automation rules can explain
 * themselves when they change the wallpaper. Declining is harmless, so this flow never nags:
 * one rationale, one request, and it gets out of the way.
 *
 * Must be constructed while the host is still initialising (a field initialiser or onCreate),
 * because it registers an activity-result launcher.
 */
class NotificationPermissionFlow(
    caller: ActivityResultCaller,
    private val activityProvider: () -> Activity,
    private val onResult: (granted: Boolean) -> Unit = {}
) {

    private val launcher = caller.registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        PermissionsManager.markRequested(activityProvider(), AppPermission.NOTIFICATIONS)
        onResult(granted)
    }

    /** Entry point. Safe to call on any API level; older devices report success immediately. */
    fun request() {
        val context: Context = activityProvider()
        // isGranted() reports true below Android 13, where the permission does not exist.
        if (PermissionsManager.isGranted(context, AppPermission.NOTIFICATIONS)) {
            onResult(true)
            return
        }

        val permission = AppPermission.NOTIFICATIONS.manifestPermissions.first()
        val showRationale =
            ActivityCompat.shouldShowRequestPermissionRationale(activityProvider(), permission)

        if (PermissionsManager.isPermanentlyDenied(
                context,
                AppPermission.NOTIFICATIONS,
                showRationale
            )
        ) {
            // Asking again would do nothing — the system has stopped showing the dialog.
            onResult(false)
            return
        }

        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.permission_notifications_title)
            .setMessage(R.string.permission_notifications_body)
            .setPositiveButton(R.string.permission_continue) { _, _ -> launcher.launch(permission) }
            .setNegativeButton(R.string.permission_not_now) { _, _ -> onResult(false) }
            .show()
    }
}

/**
 * Drives the two-step location grant that location rules depend on: foreground access first,
 * then "allow all the time" on Android 10+, where background location became a separate grant.
 *
 * Both steps are preceded by a plain-language disclosure of what the app does with location,
 * which Play's location policy requires before the system dialog appears. The flow is only ever
 * started by an explicit user action — never automatically on screen load.
 *
 * Must be constructed while the host is still initialising, because it registers launchers.
 */
class LocationPermissionFlow(
    caller: ActivityResultCaller,
    private val activityProvider: () -> Activity,
    private val onGranted: () -> Unit,
    private val onDenied: (message: String) -> Unit = {}
) {

    private val foregroundLauncher = caller.registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val activity = activityProvider()
        PermissionsManager.markRequested(activity, AppPermission.LOCATION_FOREGROUND)
        PermissionsManager.markPreciseRequested(activity)
        when {
            // Geofencing only works with precise location, so "Approximate" is not enough.
            PermissionsManager.hasFineLocation(activity) -> requestBackgroundIfNeeded()
            results.values.any { it } ->
                onDenied(activity.getString(R.string.permission_precise_location_required))
            else -> onDenied(activity.getString(R.string.permission_location_required))
        }
    }

    private val backgroundLauncher = caller.registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val activity = activityProvider()
        PermissionsManager.markRequested(activity, AppPermission.LOCATION_BACKGROUND)
        if (granted) {
            onGranted()
        } else {
            onDenied(activity.getString(R.string.permission_background_location_required))
        }
    }

    /** Entry point. Call this from a click listener, not from a lifecycle callback. */
    fun request() {
        val context: Context = activityProvider()
        if (PermissionsManager.canRunLocationRules(context)) {
            onGranted()
            return
        }

        when {
            PermissionsManager.hasFineLocation(context) -> requestBackgroundIfNeeded()
            // Only "Approximate" was granted: ask to upgrade to precise.
            PermissionsManager.isGranted(context, AppPermission.LOCATION_FOREGROUND) -> requestPrecise()
            else -> requestForeground()
        }
    }

    /**
     * Asks to upgrade "Approximate" location to "Precise". On Android 12+ that means requesting
     * fine and coarse together again, which shows the system's upgrade dialog.
     */
    private fun requestPrecise() {
        val activity = activityProvider()
        val showRationale = ActivityCompat.shouldShowRequestPermissionRationale(
            activity, Manifest.permission.ACCESS_FINE_LOCATION
        )
        if (PermissionsManager.wasPreciseRequested(activity) && !showRationale) {
            // The system will not show the dialog again; precise has to be switched on in settings.
            showSettingsDialog(R.string.permission_precise_location_required)
            return
        }

        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.permission_precise_location_title)
            .setMessage(R.string.permission_precise_location_body)
            .setPositiveButton(R.string.permission_continue) { _, _ ->
                foregroundLauncher.launch(AppPermission.LOCATION_FOREGROUND.manifestPermissions)
            }
            .setNegativeButton(R.string.permission_not_now) { _, _ ->
                onDenied(activity.getString(R.string.permission_precise_location_required))
            }
            .show()
    }

    private fun requestForeground() {
        val activity = activityProvider()
        val showRationale = AppPermission.LOCATION_FOREGROUND.manifestPermissions.any {
            ActivityCompat.shouldShowRequestPermissionRationale(activity, it)
        }

        if (PermissionsManager.isPermanentlyDenied(
                activity,
                AppPermission.LOCATION_FOREGROUND,
                showRationale
            )
        ) {
            showSettingsDialog()
            return
        }

        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.permission_location_title)
            .setMessage(R.string.permission_location_body)
            .setPositiveButton(R.string.permission_continue) { _, _ ->
                foregroundLauncher.launch(AppPermission.LOCATION_FOREGROUND.manifestPermissions)
            }
            .setNegativeButton(R.string.permission_not_now) { _, _ ->
                onDenied(activity.getString(R.string.permission_location_required))
            }
            .show()
    }

    private fun requestBackgroundIfNeeded() {
        val activity = activityProvider()

        // Before Android 10 foreground access already covers background use.
        if (!PermissionsManager.isApplicable(AppPermission.LOCATION_BACKGROUND)) {
            onGranted()
            return
        }
        if (PermissionsManager.isGranted(activity, AppPermission.LOCATION_BACKGROUND)) {
            onGranted()
            return
        }

        val permission = AppPermission.LOCATION_BACKGROUND.manifestPermissions.first()
        val showRationale =
            ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)

        if (PermissionsManager.isPermanentlyDenied(
                activity,
                AppPermission.LOCATION_BACKGROUND,
                showRationale
            )
        ) {
            showSettingsDialog()
            return
        }

        // On Android 11+ this request opens system settings rather than a dialog, so spell out
        // exactly which option the user needs to pick once they get there.
        val message = activity.getString(R.string.permission_background_location_body) +
            "\n\n" + activity.getString(R.string.permission_background_location_settings)

        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.permission_background_location_title)
            .setMessage(message)
            .setPositiveButton(R.string.permission_continue) { _, _ ->
                backgroundLauncher.launch(permission)
            }
            .setNegativeButton(R.string.permission_not_now) { _, _ ->
                onDenied(activity.getString(R.string.permission_background_location_required))
            }
            .show()
    }

    private fun showSettingsDialog(deniedMessage: Int = R.string.permission_location_required) {
        val activity = activityProvider()
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.permission_denied_forever_title)
            .setMessage(R.string.permission_denied_forever_body)
            .setPositiveButton(R.string.permission_open_settings) { _, _ ->
                PermissionsManager.openAppSettings(activity)
            }
            .setNegativeButton(R.string.cancel) { _, _ ->
                onDenied(activity.getString(deniedMessage))
            }
            .show()
    }
}
