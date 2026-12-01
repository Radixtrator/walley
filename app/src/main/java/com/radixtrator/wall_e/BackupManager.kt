package com.radixtrator.wall_e

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import com.radixtrator.wall_e.data.AppStore
import com.radixtrator.wall_e.data.Album
import com.radixtrator.wall_e.data.BackupData
import com.radixtrator.wall_e.data.BackupSettings
import com.radixtrator.wall_e.data.BackupSettingsDto
import com.radixtrator.wall_e.data.LocationRule
import com.radixtrator.wall_e.data.TimeRule
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Handles backup and restore of all app data.
 */
object BackupManager {
    
    private const val TAG = "BackupManager"
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    
    /** The whole backup as JSON: albums, rules and settings. */
    fun backupJson(context: Context): String = gson.toJson(gatherBackupData(context))

    /**
     * Writes a backup to [uri], a document the user picked or created through the Storage Access
     * Framework (so no storage permission is needed). Truncates any previous contents.
     */
    fun writeBackup(context: Context, uri: Uri): Boolean = try {
        val json = backupJson(context)
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray()) }
            ?: throw java.io.IOException("Could not open $uri")
        AppLogger.i("Backup written")
        true
    } catch (e: Exception) {
        Log.e(TAG, "Failed to write backup", e)
        AppLogger.e("Backup failed: ${e.message}")
        false
    }

    /** Suggested file name for a manual backup, e.g. walley-backup-2026-12-01.json. */
    fun suggestedFileName(): String =
        "walley-backup-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".json"

    /**
     * Restores app data from a backup file.
     * 
     * @param uri The URI of the backup file to restore from
     * @return true if restore was successful, false otherwise
     */
    fun restoreBackup(context: Context, uri: Uri): RestoreResult {
        try {
            Log.d(TAG, "Restoring backup from: $uri")
            
            // Read the JSON file
            val json = context.contentResolver.openInputStream(uri)?.use { stream ->
                stream.bufferedReader().readText()
            } ?: return RestoreResult.Error("Could not read backup file")
            
            // Parse and validate everything before touching stored data, so a wrong or damaged
            // file can never wipe or half-replace the user's albums and rules.
            val backup = parseBackup(json)
                ?: return RestoreResult.Error("This file isn't a Walley backup")

            if (backup.version > BackupData.CURRENT_VERSION) {
                return RestoreResult.Error("Backup is from a newer app version")
            }

            if (!AppStore.replaceAll(context, backup.albums, backup.locationRules, backup.timeRules)) {
                return RestoreResult.Error("Could not save the restored data")
            }
            backup.settings?.let { restoreSettings(context, it) }
            MyWallpaperService.notifyAlbumsChanged(context)
            Log.d(TAG, "Backup restored successfully")
            AppLogger.i("Backup restored: ${backup.albums.size} albums, ${backup.locationRules.size} location rules, ${backup.timeRules.size} time rules")
            
            return RestoreResult.Success(
                albumCount = backup.albums.size,
                locationRuleCount = backup.locationRules.size,
                timeRuleCount = backup.timeRules.size
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to restore backup", e)
            AppLogger.e("Restore failed: ${e.message}")
            return RestoreResult.Error("Restore failed: ${e.message}")
        }
    }
    
    private fun gatherBackupData(context: Context): BackupData {
        val settingsPrefs = context.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
        
        val albums = AppStore.loadAlbums(context)
        val locationRules = AppStore.loadLocationRules(context)
        val timeRules = AppStore.loadTimeRules(context)

        // Load settings
        val settings = BackupSettings(
            intervalValue = settingsPrefs.getInt("interval_value", 5),
            intervalUnit = settingsPrefs.getInt("interval_unit", 1),
            randomOrder = settingsPrefs.getBoolean("random_order", false),
            doubleTapEnabled = settingsPrefs.getBoolean("double_tap_enabled", true),
            blurLockscreen = settingsPrefs.getBoolean("blur_lockscreen", false),
            blurStrength = settingsPrefs.getInt("blur_strength", 50),
            rulePriority = settingsPrefs.getInt("rule_priority", 0)
        )
        
        return BackupData(
            albums = albums,
            locationRules = locationRules,
            timeRules = timeRules,
            settings = settings
        )
    }
    
    private class ParsedBackup(
        val version: Int,
        val albums: List<Album>,
        val locationRules: List<LocationRule>,
        val timeRules: List<TimeRule>,
        val settings: BackupSettings?
    )

    /**
     * Returns null unless [json] is a Walley backup: a JSON object with a positive `version`
     * and `albums`, `locationRules` and `timeRules` arrays. Entries inside are normalised the
     * same way stored data is, so missing fields get their defaults instead of 0/false/null.
     */
    private fun parseBackup(json: String): ParsedBackup? {
        val root = try {
            JsonParser.parseString(json).takeIf { it.isJsonObject }?.asJsonObject
        } catch (e: Exception) {
            null
        } ?: return null

        val version = root.get("version")
            ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
            ?.asInt?.takeIf { it >= 1 } ?: return null

        fun array(name: String): String? =
            root.get(name)?.takeIf { it.isJsonArray }?.toString()

        val albums = array("albums")?.let { AppStore.parseAlbums(it) } ?: return null
        val locationRules = array("locationRules")?.let { AppStore.parseLocationRules(it) } ?: return null
        val timeRules = array("timeRules")?.let { AppStore.parseTimeRules(it) } ?: return null

        val settings = root.get("settings")?.takeIf { it.isJsonObject }?.let {
            try {
                gson.fromJson(it, BackupSettingsDto::class.java)?.toSettings()
            } catch (e: Exception) {
                null
            }
        }

        return ParsedBackup(version, albums, locationRules, timeRules, settings)
    }

    private fun restoreSettings(context: Context, settings: BackupSettings) {
        val prefs = context.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
        prefs.edit().apply {
            putInt("interval_value", settings.intervalValue)
            putInt("interval_unit", settings.intervalUnit)
            putBoolean("random_order", settings.randomOrder)
            putBoolean("double_tap_enabled", settings.doubleTapEnabled)
            putBoolean("blur_lockscreen", settings.blurLockscreen)
            putInt("blur_strength", settings.blurStrength)
            putInt("rule_priority", settings.rulePriority)
            apply()
        }
        Log.d(TAG, "Restored settings")
    }
    
    sealed class RestoreResult {
        data class Success(
            val albumCount: Int,
            val locationRuleCount: Int,
            val timeRuleCount: Int
        ) : RestoreResult()
        
        data class Error(val message: String) : RestoreResult()
    }
}
