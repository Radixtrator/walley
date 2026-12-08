package com.radixtrator.wall_e.permissions

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Single source of truth for every runtime permission the app asks for.
 *
 * Android only reports "denied" for a permission that was never requested and one the user
 * permanently denied, so we record what we have asked for. That lets the UI tell the two apart
 * and send the user to system settings instead of firing a request that will never show a dialog.
 */
object PermissionsManager {

    private const val PREFS_NAME = "permission_prefs"
    private const val KEY_REQUESTED_PREFIX = "requested_"
    private const val KEY_PRECISE_REQUESTED = "requested_precise_location"

    /**
     * The permissions this app can ask for. Note that reading images is deliberately absent:
     * albums are populated through the Storage Access Framework, which grants per-URI access
     * without any broad media permission.
     */
    enum class AppPermission(val manifestPermissions: Array<String>, val minSdk: Int) {
        NOTIFICATIONS(
            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
            Build.VERSION_CODES.TIRAMISU
        ),
        LOCATION_FOREGROUND(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ),
            Build.VERSION_CODES.M
        ),
        LOCATION_BACKGROUND(
            arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
            Build.VERSION_CODES.Q
        )
    }

    /**
     * True when the permission exists on this device. Below its introducing API level a
     * permission is granted at install time (or simply has no meaning), so callers should treat
     * a non-applicable permission as already satisfied.
     */
    fun isApplicable(permission: AppPermission): Boolean =
        Build.VERSION.SDK_INT >= permission.minSdk

    /**
     * True when the permission is usable. For [AppPermission.LOCATION_FOREGROUND] either fine or
     * coarse access counts here (enough for the map's "my location"); location rules need more,
     * see [canRunLocationRules].
     */
    fun isGranted(context: Context, permission: AppPermission): Boolean {
        if (!isApplicable(permission)) return true
        return permission.manifestPermissions.any { isGranted(context, it) }
    }

    private fun isGranted(context: Context, manifestPermission: String): Boolean =
        ContextCompat.checkSelfPermission(context, manifestPermission) ==
            PackageManager.PERMISSION_GRANTED

    /** True once precise location has been granted, which location rules need. */
    fun hasFineLocation(context: Context): Boolean =
        isGranted(context, Manifest.permission.ACCESS_FINE_LOCATION)

    /**
     * Everything location rules need: *precise* foreground location ("Approximate" is blurred
     * by a few kilometres, far coarser than a rule's radius), plus background location on
     * Android 10+ where it became a separate grant.
     */
    fun canRunLocationRules(context: Context): Boolean =
        hasFineLocation(context) &&
            isGranted(context, AppPermission.LOCATION_BACKGROUND)

    /** Records that we have asked to upgrade "Approximate" location to "Precise". */
    fun markPreciseRequested(context: Context) {
        prefs(context).edit().putBoolean(KEY_PRECISE_REQUESTED, true).apply()
    }

    fun wasPreciseRequested(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PRECISE_REQUESTED, false)

    /** Records that we have shown the system dialog for a permission at least once. */
    fun markRequested(context: Context, permission: AppPermission) {
        prefs(context).edit()
            .putBoolean(KEY_REQUESTED_PREFIX + permission.name, true)
            .apply()
    }

    fun wasRequested(context: Context, permission: AppPermission): Boolean =
        prefs(context).getBoolean(KEY_REQUESTED_PREFIX + permission.name, false)

    /**
     * True when asking again is pointless because the system will no longer show a dialog:
     * we have asked before, the user did not grant it, and Android is no longer offering a
     * rationale. The caller should route the user to app settings instead.
     */
    fun isPermanentlyDenied(
        context: Context,
        permission: AppPermission,
        shouldShowRationale: Boolean
    ): Boolean = isApplicable(permission) &&
        !isGranted(context, permission) &&
        wasRequested(context, permission) &&
        !shouldShowRationale

    /** Opens this app's entry in Android's system settings. */
    fun openAppSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
