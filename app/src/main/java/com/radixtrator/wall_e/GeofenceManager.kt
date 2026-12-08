package com.radixtrator.wall_e

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.net.Uri
import android.util.Log
import androidx.core.location.LocationManagerCompat
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.radixtrator.wall_e.data.AppStore
import com.radixtrator.wall_e.data.LocationRule
import com.radixtrator.wall_e.permissions.PermissionsManager

/**
 * Keeps the system's proximity alerts in line with the enabled location rules.
 *
 * Uses Android's own [LocationManager.addProximityAlert] rather than Play services, so location
 * rules work on phones without Google and the app can ship on F-Droid. Each rule gets one alert,
 * told apart by the rule id in its intent's data URI.
 *
 * What is registered is tracked in prefs (rule id + centre + radius), so an edit only adds or
 * removes the alerts that actually changed. A newly added alert fires "entering" straight away
 * if the phone is already inside it, so re-adding an unchanged one would re-apply a rule nobody
 * asked for; [GeofenceBroadcastReceiver] also ignores an entry for a rule already in effect.
 *
 * The system forgets every alert on reboot and when the app is updated; those paths call
 * [setupGeofences] with `forceReRegister`, which adds everything again.
 */
class GeofenceManager(context: Context) {

    private val context: Context = context.applicationContext

    private val locationManager: LocationManager? =
        this.context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    /** Reconciles registered alerts with [rules]. Synchronous. */
    @SuppressLint("MissingPermission")
    fun setupGeofences(rules: List<LocationRule>, forceReRegister: Boolean = false) {
        if (!hasLocationPermission()) {
            Log.e(TAG, "Location permission not granted")
            // Alerts cannot fire without permission. Forget them, so they are all added again
            // once access is back, whichever code path notices first.
            forgetRegistered(context)
            return
        }
        val lm = locationManager ?: return

        val enabled = rules.filter { it.isEnabled }
        if (enabled.size > MAX_GEOFENCES) {
            Log.w(TAG, "${enabled.size} enabled rules; only the first $MAX_GEOFENCES get an alert")
            AppLogger.w("Only $MAX_GEOFENCES location rules can run at once; ${enabled.size - MAX_GEOFENCES} skipped")
        }
        val desired = enabled.take(MAX_GEOFENCES).associateBy { it.id.toString() }

        val plan = synchronized(lock) {
            val prefs = prefs(context)
            val registered = loadRegistered(context)
            val force = forceReRegister || prefs.getBoolean(KEY_NEEDS_FULL, false)

            val removeIds = (registered.keys - desired.keys).toList()
            val add = desired.filter { (id, rule) ->
                force || registered[id] != signature(rule)
            }.values.toList()
            prefs.edit()
                .putStringSet(KEY_REGISTERED, desired.values.map { encode(it) }.toSet())
                .putBoolean(KEY_NEEDS_FULL, false)
                .apply()
            Plan(removeIds, add)
        }

        if (plan.isEmpty()) {
            Log.d(TAG, "Proximity alerts already up to date")
            return
        }

        plan.removeIds.forEach { id -> id.toLongOrNull()?.let { remove(lm, it) } }

        val failed = mutableSetOf<String>()
        plan.add.forEach { rule ->
            try {
                // Adding again with the same PendingIntent replaces the old alert.
                lm.addProximityAlert(
                    rule.latitude, rule.longitude, rule.radiusMeters, NEVER_EXPIRE,
                    alertIntent(rule.id, create = true)!!
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to add proximity alert for rule ${rule.id}", e)
                failed += rule.id.toString()
            }
        }
        if (failed.isNotEmpty()) {
            AppLogger.e("Failed to register ${failed.size} location rule(s)")
            // Forget them so the next sync tries again.
            synchronized(lock) {
                val kept = loadRegistered(context).filterKeys { it !in failed }
                prefs(context).edit()
                    .putStringSet(KEY_REGISTERED, kept.map { (id, sig) -> "$id$SEP$sig" }.toSet())
                    .apply()
            }
        }
        Log.d(TAG, "Removed ${plan.removeIds.size}, added ${plan.add.size - failed.size} proximity alerts")
    }

    fun removeAllGeofences() {
        val ids = synchronized(lock) { loadRegistered(context).keys }
        forgetRegistered(context)
        val lm = locationManager ?: return
        val ruleIds = ids.mapNotNull { it.toLongOrNull() } +
            AppStore.loadLocationRules(context).map { it.id }
        ruleIds.distinct().forEach { remove(lm, it) }
    }

    private fun remove(lm: LocationManager, ruleId: Long) {
        val intent = alertIntent(ruleId, create = false) ?: return
        try {
            lm.removeProximityAlert(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to remove proximity alert for rule $ruleId", e)
        }
        intent.cancel()
    }

    /**
     * The intent an alert for [ruleId] delivers. Mutable: the system adds whether the phone is
     * entering or leaving. With [create] false, null when none exists.
     */
    private fun alertIntent(ruleId: Long, create: Boolean): PendingIntent? {
        val intent = Intent(context, GeofenceBroadcastReceiver::class.java)
            .setAction(GeofenceBroadcastReceiver.ACTION_PROXIMITY)
            .setData(Uri.parse("walley-rule://location/$ruleId"))
        val flags = PendingIntent.FLAG_MUTABLE or
            if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE
        return PendingIntent.getBroadcast(context, 0, intent, flags)
    }

    /**
     * Background location is a separate grant only from Android 10. Requiring it unconditionally
     * meant alerts were never registered at all on Android 7-9, where the permission does not
     * exist and can never be granted.
     */
    private fun hasLocationPermission(): Boolean =
        PermissionsManager.canRunLocationRules(context)

    private class Plan(val removeIds: List<String>, val add: List<LocationRule>) {
        fun isEmpty() = removeIds.isEmpty() && add.isEmpty()
    }

    companion object {
        private const val TAG = "GeofenceManager"

        /** A sane ceiling; each alert keeps the system checking the phone's position. */
        const val MAX_GEOFENCES = 100

        private const val NEVER_EXPIRE = -1L

        private const val PREFS_NAME = "geofence_prefs"
        private const val KEY_REGISTERED = "registered_geofences"
        private const val KEY_NEEDS_FULL = "needs_full_registration"
        private const val SEP = "|"
        private const val RESYNC_WORK = "geofence_resync_work"

        private val lock = Any()

        private fun prefs(context: Context) =
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        internal fun signature(rule: LocationRule): String =
            "${rule.latitude},${rule.longitude},${rule.radiusMeters}"

        private fun encode(rule: LocationRule): String = "${rule.id}$SEP${signature(rule)}"

        /** id -> signature of what we believe is registered with the system. */
        private fun loadRegistered(context: Context): Map<String, String> =
            prefs(context).getStringSet(KEY_REGISTERED, emptySet()).orEmpty()
                .mapNotNull { entry ->
                    val id = entry.substringBefore(SEP, "")
                    if (id.isEmpty()) null else id to entry.substringAfter(SEP)
                }
                .toMap()

        /**
         * Forget what we registered, so the next sync adds every geofence again. Call when
         * location rules cannot run (e.g. permission was taken away).
         */
        fun forgetRegistered(context: Context) = synchronized(lock) {
            prefs(context).edit().remove(KEY_REGISTERED).apply()
        }

        internal fun cancelResync(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(RESYNC_WORK)
        }

        fun isLocationEnabled(context: Context): Boolean {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
            return LocationManagerCompat.isLocationEnabled(lm)
        }
    }
}

/**
 * Re-registered geofences once location was switched back on, back when Play services dropped
 * them. Proximity alerts survive location being off, so this only cleans up a job an older
 * version may have left queued: it re-syncs once and cancels itself.
 */
class GeofenceResyncWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        try {
            val rules = AppStore.loadLocationRules(applicationContext)
            if (rules.any { it.isEnabled }) GeofenceManager(applicationContext).setupGeofences(rules)
        } catch (e: Exception) {
            Log.w("GeofenceResyncWorker", "Re-syncing proximity alerts failed", e)
        }
        GeofenceManager.cancelResync(applicationContext)
        return Result.success()
    }
}
