package com.radixtrator.wall_e

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.util.Log
import androidx.core.location.LocationManagerCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingClient
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.radixtrator.wall_e.data.AppStore
import com.radixtrator.wall_e.data.LocationRule
import com.radixtrator.wall_e.permissions.PermissionsManager
import java.util.concurrent.TimeUnit

/**
 * Keeps Play services' geofences in line with the enabled location rules.
 *
 * What is registered is tracked in prefs (rule id + centre + radius), so an edit only adds or
 * removes the geofences that actually changed. Re-adding an unchanged geofence would make it
 * fire ENTER again for wherever the user currently is, re-applying a rule nobody asked for.
 * Only genuinely new geofences (a new or re-enabled rule, or one moved to a new spot) get an
 * initial ENTER trigger.
 *
 * Play services forgets every geofence on reboot, when location is switched off and (for
 * safety) after an app update; those paths call [setupGeofences] with `forceReRegister`, which
 * re-adds everything without an initial trigger.
 */
class GeofenceManager(context: Context) {

    private val context: Context = context.applicationContext

    private val geofencingClient: GeofencingClient = LocationServices.getGeofencingClient(this.context)

    private val geofencePendingIntent: PendingIntent by lazy {
        val intent = Intent(this.context, GeofenceBroadcastReceiver::class.java)
        PendingIntent.getBroadcast(
            this.context,
            0,
            intent,
            // Mutable: Play services fills in the transition details.
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
    }

    /**
     * Reconciles registered geofences with [rules]. The returned task completes once Play
     * services has processed every change (callers in a BroadcastReceiver wait for it).
     */
    @SuppressLint("MissingPermission")
    fun setupGeofences(rules: List<LocationRule>, forceReRegister: Boolean = false): Task<Void> {
        if (!hasLocationPermission()) {
            Log.e(TAG, "Location permission not granted")
            // Without permission Play services drops our geofences. Forget them, so they are all
            // added again once access is back, whichever code path notices first.
            forgetRegistered(context)
            return Tasks.forResult(null)
        }

        val enabled = rules.filter { it.isEnabled }
        if (enabled.size > MAX_GEOFENCES) {
            Log.w(TAG, "${enabled.size} enabled rules; only the first $MAX_GEOFENCES get a geofence")
            AppLogger.w("Only $MAX_GEOFENCES location rules can run at once; ${enabled.size - MAX_GEOFENCES} skipped")
        }
        val desired = enabled.take(MAX_GEOFENCES).associateBy { it.id.toString() }

        val plan = synchronized(lock) {
            val prefs = prefs(context)
            val registered = loadRegistered(context)
            val force = forceReRegister || prefs.getBoolean(KEY_NEEDS_FULL, false)

            val removeIds = (registered.keys - desired.keys).toList()
            val withTrigger = mutableListOf<LocationRule>()
            val withoutTrigger = mutableListOf<LocationRule>()
            desired.forEach { (id, rule) ->
                val old = registered[id]
                when {
                    old == null -> withTrigger += rule                       // new / re-enabled
                    old == signature(rule) -> if (force) withoutTrigger += rule // unchanged
                    sameCentre(old, rule) -> withoutTrigger += rule            // radius changed
                    else -> withTrigger += rule                              // moved
                }
            }
            // Record the target state up front, so a second call racing this one diffs against
            // it; anything that then fails to register is dropped again below.
            prefs.edit()
                .putStringSet(KEY_REGISTERED, desired.values.map { encode(it) }.toSet())
                .putBoolean(KEY_NEEDS_FULL, false)
                .apply()
            Plan(removeIds, withTrigger, withoutTrigger)
        }

        if (plan.isEmpty()) {
            Log.d(TAG, "Geofences already up to date")
            return Tasks.forResult(null)
        }

        val tasks = mutableListOf<Task<Void>>()
        if (plan.removeIds.isNotEmpty()) {
            tasks += geofencingClient.removeGeofences(plan.removeIds)
                .addOnSuccessListener { Log.d(TAG, "Removed ${plan.removeIds.size} geofences") }
                .addOnFailureListener { e -> Log.e(TAG, "Failed to remove geofences", e) }
        }
        // Adding a geofence whose id is already registered replaces it, so changed geofences
        // need no separate removal.
        tasks += add(plan.withTrigger, GeofencingRequest.INITIAL_TRIGGER_ENTER)
        tasks += add(plan.withoutTrigger, 0)
        return Tasks.whenAll(tasks)
    }

    @SuppressLint("MissingPermission")
    private fun add(rules: List<LocationRule>, initialTrigger: Int): List<Task<Void>> {
        if (rules.isEmpty()) return emptyList()
        val request = GeofencingRequest.Builder()
            .setInitialTrigger(initialTrigger)
            .addGeofences(rules.map { it.toGeofence() })
            .build()
        val task = geofencingClient.addGeofences(request, geofencePendingIntent)
            .addOnSuccessListener { Log.d(TAG, "Added ${rules.size} geofences") }
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to add geofences", e)
                AppLogger.e("Failed to register geofences: ${e.message}")
                // Forget them so the next sync tries again.
                val failedIds = rules.map { it.id.toString() }.toSet()
                synchronized(lock) {
                    val kept = loadRegistered(context).filterKeys { it !in failedIds }
                    prefs(context).edit()
                        .putStringSet(KEY_REGISTERED, kept.map { (id, sig) -> "$id$SEP$sig" }.toSet())
                        .apply()
                }
            }
        return listOf(task)
    }

    fun removeAllGeofences(): Task<Void> {
        forgetRegistered(context)
        return geofencingClient.removeGeofences(geofencePendingIntent)
            .addOnSuccessListener {
                Log.d(TAG, "Successfully removed all geofences")
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to remove geofences", e)
            }
    }

    /**
     * Background location is a separate grant only from Android 10. Requiring it unconditionally
     * meant geofences were never registered at all on Android 7-9, where the permission does not
     * exist and can never be granted.
     */
    private fun hasLocationPermission(): Boolean =
        PermissionsManager.canRunLocationRules(context)

    private fun LocationRule.toGeofence(): Geofence = Geofence.Builder()
        .setRequestId(id.toString())
        .setCircularRegion(latitude, longitude, radiusMeters)
        .setExpirationDuration(Geofence.NEVER_EXPIRE)
        // ENTER/EXIT only: rules never use DWELL, so no loitering delay is needed.
        .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
        .build()

    private class Plan(
        val removeIds: List<String>,
        val withTrigger: List<LocationRule>,
        val withoutTrigger: List<LocationRule>
    ) {
        fun isEmpty() = removeIds.isEmpty() && withTrigger.isEmpty() && withoutTrigger.isEmpty()
    }

    companion object {
        private const val TAG = "GeofenceManager"

        /** Play services allows at most 100 geofences per app. */
        const val MAX_GEOFENCES = 100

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

        private fun sameCentre(oldSignature: String, rule: LocationRule): Boolean =
            oldSignature.substringBeforeLast(',') == "${rule.latitude},${rule.longitude}"

        /** id -> signature of what we believe is registered with Play services. */
        private fun loadRegistered(context: Context): Map<String, String> =
            prefs(context).getStringSet(KEY_REGISTERED, emptySet()).orEmpty()
                .mapNotNull { entry ->
                    val id = entry.substringBefore(SEP, "")
                    if (id.isEmpty()) null else id to entry.substringAfter(SEP)
                }
                .toMap()

        /**
         * Forget what we registered, so the next sync adds every geofence again. Call when
         * location rules cannot run (e.g. permission was taken away), since Play services
         * drops the geofences then.
         */
        fun forgetRegistered(context: Context) = synchronized(lock) {
            prefs(context).edit().remove(KEY_REGISTERED).apply()
        }

        /**
         * Play services dropped all geofences (location was switched off). The next sync must
         * re-add everything, and a periodic job retries until location is back on — the
         * location-on broadcast is not delivered to manifest receivers on Android 8+.
         */
        fun onGeofencesLost(context: Context) {
            prefs(context).edit().putBoolean(KEY_NEEDS_FULL, true).apply()
            val request = PeriodicWorkRequestBuilder<GeofenceResyncWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                RESYNC_WORK, ExistingPeriodicWorkPolicy.KEEP, request
            )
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

/** Re-registers geofences once location is switched back on, then stops itself. */
class GeofenceResyncWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val rules = AppStore.loadLocationRules(applicationContext)
        if (rules.none { it.isEnabled }) {
            GeofenceManager.cancelResync(applicationContext)
            return Result.success()
        }
        if (!GeofenceManager.isLocationEnabled(applicationContext) ||
            !PermissionsManager.canRunLocationRules(applicationContext)
        ) {
            return Result.success() // Try again next period.
        }
        return try {
            Tasks.await(
                GeofenceManager(applicationContext).setupGeofences(rules, forceReRegister = true),
                30, TimeUnit.SECONDS
            )
            GeofenceManager.cancelResync(applicationContext)
            Result.success()
        } catch (e: Exception) {
            Log.w("GeofenceResyncWorker", "Re-registering geofences failed", e)
            Result.success()
        }
    }
}
