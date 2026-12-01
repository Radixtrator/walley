package com.radixtrator.wall_e.data

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.reflect.TypeToken

/**
 * The single place albums and rules are read from and written to.
 *
 * Every read-modify-write runs under one lock against the *stored* list, never a cached copy,
 * so the UI, the rule workers, the geofence receiver and the cleanup worker cannot overwrite
 * each other's changes. SharedPreferences updates its in-memory map synchronously on `apply()`,
 * so a read that follows a write under the lock always sees it.
 *
 * Parsing goes through nullable DTOs rather than straight into the Kotlin data classes: Gson
 * builds objects without running constructors, so a field missing from older JSON would
 * otherwise come back as 0/false/null instead of its declared default.
 */
object AppStore {

    private const val TAG = "AppStore"

    const val ALBUM_PREFS = "album_prefs"
    const val KEY_ALBUMS = "albums"
    const val LOCATION_RULE_PREFS = "location_rules_prefs"
    const val KEY_LOCATION_RULES = "location_rules"
    const val TIME_RULE_PREFS = "time_rules_prefs"
    const val KEY_TIME_RULES = "time_rules"

    const val DEFAULT_RADIUS_METERS = 100f
    private val ALL_DAYS = listOf(1, 2, 3, 4, 5, 6, 7)

    private val lock = Any()
    private val gson = Gson()

    // ---- Albums -----------------------------------------------------------------------------

    fun loadAlbums(context: Context): List<Album> = synchronized(lock) {
        readAlbums(context) ?: emptyList()
    }

    /** Like [loadAlbums], but null when the stored albums exist and cannot be read. */
    fun loadAlbumsOrNull(context: Context): List<Album>? = synchronized(lock) {
        readAlbums(context)
    }

    /**
     * Applies [transform] to the stored albums and saves the result.
     * Returns the saved list, or null when the stored JSON is unreadable (nothing is written,
     * so a parse failure can never be turned into an empty list on disk).
     */
    fun updateAlbums(context: Context, transform: (List<Album>) -> List<Album>): List<Album>? =
        synchronized(lock) {
            val current = readAlbums(context) ?: return null
            val updated = transform(current)
            if (updated != current) {
                prefs(context, ALBUM_PREFS).edit().putString(KEY_ALBUMS, gson.toJson(updated)).apply()
            }
            updated
        }

    // ---- Location rules ---------------------------------------------------------------------

    fun loadLocationRules(context: Context): List<LocationRule> = synchronized(lock) {
        readLocationRules(context) ?: emptyList()
    }

    fun updateLocationRules(
        context: Context,
        transform: (List<LocationRule>) -> List<LocationRule>
    ): List<LocationRule>? = synchronized(lock) {
        val current = readLocationRules(context) ?: return null
        val updated = transform(current)
        if (updated != current) {
            prefs(context, LOCATION_RULE_PREFS).edit()
                .putString(KEY_LOCATION_RULES, gson.toJson(updated)).apply()
        }
        updated
    }

    // ---- Time rules -------------------------------------------------------------------------

    fun loadTimeRules(context: Context): List<TimeRule> = synchronized(lock) {
        readTimeRules(context) ?: emptyList()
    }

    fun updateTimeRules(
        context: Context,
        transform: (List<TimeRule>) -> List<TimeRule>
    ): List<TimeRule>? = synchronized(lock) {
        val current = readTimeRules(context) ?: return null
        val updated = transform(current)
        if (updated != current) {
            prefs(context, TIME_RULE_PREFS).edit()
                .putString(KEY_TIME_RULES, gson.toJson(updated)).apply()
        }
        updated
    }

    // ---- Restore ----------------------------------------------------------------------------

    /**
     * Replaces all albums and rules in one locked step. Each file is committed synchronously so
     * the caller only reports success once everything is on disk.
     */
    fun replaceAll(
        context: Context,
        albums: List<Album>,
        locationRules: List<LocationRule>,
        timeRules: List<TimeRule>
    ): Boolean = synchronized(lock) {
        val ok1 = prefs(context, ALBUM_PREFS).edit()
            .putString(KEY_ALBUMS, gson.toJson(albums)).commit()
        val ok2 = prefs(context, LOCATION_RULE_PREFS).edit()
            .putString(KEY_LOCATION_RULES, gson.toJson(locationRules)).commit()
        val ok3 = prefs(context, TIME_RULE_PREFS).edit()
            .putString(KEY_TIME_RULES, gson.toJson(timeRules)).commit()
        ok1 && ok2 && ok3
    }

    // ---- Parsing (also used to validate backups) --------------------------------------------

    /** Returns null if [json] is not a list of albums. */
    fun parseAlbums(json: String): List<Album>? =
        parseList<AlbumDto>(json, object : TypeToken<List<AlbumDto?>>() {})?.mapNotNull { it.toAlbum() }

    fun parseLocationRules(json: String): List<LocationRule>? =
        parseList<LocationRuleDto>(json, object : TypeToken<List<LocationRuleDto?>>() {})
            ?.mapNotNull { it.toRule() }

    fun parseTimeRules(json: String): List<TimeRule>? =
        parseList<TimeRuleDto>(json, object : TypeToken<List<TimeRuleDto?>>() {})
            ?.mapNotNull { it.toRule() }

    internal fun AlbumDto.toAlbum(): Album? {
        val id = id ?: return null
        return Album(
            id = id,
            name = name?.takeIf { it.isNotBlank() } ?: "Untitled album",
            imageUris = imageUris.orEmpty().filterNotNull().distinct(),
            isInSlideshow = isInSlideshow ?: false,
            folderUri = folderUri,
            screen = AlbumScreen.entries.firstOrNull { it.name == screen } ?: AlbumScreen.BOTH
        )
    }

    internal fun LocationRuleDto.toRule(): LocationRule? {
        val id = id ?: return null
        val lat = latitude?.takeIf { it in -90.0..90.0 } ?: return null
        val lon = longitude?.takeIf { it in -180.0..180.0 } ?: return null
        return LocationRule(
            id = id,
            locationName = locationName ?: "Location",
            latitude = lat,
            longitude = lon,
            triggerOnArrive = triggerOnArrive ?: true,
            albumIds = albumIds.orEmpty().filterNotNull(),
            radiusMeters = radiusMeters?.takeIf { it > 0f && it.isFinite() } ?: DEFAULT_RADIUS_METERS,
            isEnabled = isEnabled ?: true
        )
    }

    internal fun TimeRuleDto.toRule(): TimeRule? {
        val id = id ?: return null
        val days = daysOfWeek?.filterNotNull()?.filter { it in 1..7 }?.distinct()
        return TimeRule(
            id = id,
            ruleName = ruleName ?: "Time rule",
            startHour = (startHour ?: 0).coerceIn(0, 23),
            startMinute = (startMinute ?: 0).coerceIn(0, 59),
            endHour = (endHour ?: 0).coerceIn(0, 23),
            endMinute = (endMinute ?: 0).coerceIn(0, 59),
            daysOfWeek = if (days.isNullOrEmpty()) ALL_DAYS else days,
            albumIds = albumIds.orEmpty().filterNotNull(),
            isEnabled = isEnabled ?: true
        )
    }

    // ---- Internals --------------------------------------------------------------------------

    private fun prefs(context: Context, name: String) =
        context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    /** null = stored data exists but is unreadable; empty list = nothing stored yet. */
    private fun readAlbums(context: Context): List<Album>? {
        val json = prefs(context, ALBUM_PREFS).getString(KEY_ALBUMS, null) ?: return emptyList()
        return parseAlbums(json).also { if (it == null) Log.e(TAG, "Stored albums are unreadable") }
    }

    private fun readLocationRules(context: Context): List<LocationRule>? {
        val json = prefs(context, LOCATION_RULE_PREFS).getString(KEY_LOCATION_RULES, null)
            ?: return emptyList()
        return parseLocationRules(json).also { if (it == null) Log.e(TAG, "Stored location rules are unreadable") }
    }

    private fun readTimeRules(context: Context): List<TimeRule>? {
        val json = prefs(context, TIME_RULE_PREFS).getString(KEY_TIME_RULES, null)
            ?: return emptyList()
        return parseTimeRules(json).also { if (it == null) Log.e(TAG, "Stored time rules are unreadable") }
    }

    private fun <T> parseList(json: String, token: TypeToken<List<T?>>): List<T>? = try {
        // "null" is what an earlier restore bug could write; treat it as an empty list.
        if (json.trim() == "null") emptyList()
        else gson.fromJson<List<T?>>(json, token.type)?.filterNotNull()
    } catch (e: JsonParseException) {
        null
    } catch (e: IllegalStateException) {
        null
    }
}

// Nullable mirrors of the stored JSON. Field names must match the data classes exactly.

internal data class AlbumDto(
    val id: Long? = null,
    val name: String? = null,
    val imageUris: List<String?>? = null,
    val isInSlideshow: Boolean? = null,
    val folderUri: String? = null,
    val screen: String? = null
)

internal data class LocationRuleDto(
    val id: Long? = null,
    val locationName: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val triggerOnArrive: Boolean? = null,
    val albumIds: List<Long?>? = null,
    val radiusMeters: Float? = null,
    val isEnabled: Boolean? = null
)

internal data class TimeRuleDto(
    val id: Long? = null,
    val ruleName: String? = null,
    val startHour: Int? = null,
    val startMinute: Int? = null,
    val endHour: Int? = null,
    val endMinute: Int? = null,
    val daysOfWeek: List<Int?>? = null,
    val albumIds: List<Long?>? = null,
    val isEnabled: Boolean? = null
)
