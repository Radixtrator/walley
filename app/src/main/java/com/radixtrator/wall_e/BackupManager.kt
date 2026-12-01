package com.radixtrator.wall_e

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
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
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Handles backup and restore of all app data.
 */
object BackupManager {
    
    private const val TAG = "BackupManager"
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    
    /**
     * Creates a backup of all app data and saves it to the Downloads folder.
     * 
     * @return The URI of the created backup file, or null if failed
     */
    fun createBackup(context: Context): Uri? {
        try {
            Log.d(TAG, "Creating backup...")
            
            // Gather all data
            val backupData = gatherBackupData(context)
            
            // Convert to JSON
            val json = gson.toJson(backupData)
            
            // Generate filename with timestamp
            val timestamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
            val filename = "wall_e_backup_$timestamp.json"
            
            // Save to Downloads folder
            val uri = saveToDownloads(context, filename, json)
            
            if (uri != null) {
                Log.d(TAG, "Backup created successfully: $uri")
                AppLogger.i("Backup created: $filename")
            }
            
            return uri
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create backup", e)
            AppLogger.e("Backup failed: ${e.message}")
            return null
        }
    }
    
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
    
    private fun saveToDownloads(context: Context, filename: String, content: String): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Android 10+ use MediaStore
            val contentValues = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, filename)
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            
            val uri = context.contentResolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                contentValues
            ) ?: return null
            
            context.contentResolver.openOutputStream(uri)?.use { stream ->
                stream.write(content.toByteArray())
            }
            
            contentValues.clear()
            contentValues.put(MediaStore.Downloads.IS_PENDING, 0)
            context.contentResolver.update(uri, contentValues, null, null)
            
            uri
        } else {
            // Legacy storage
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val file = File(downloadsDir, filename)
            FileOutputStream(file).use { stream ->
                stream.write(content.toByteArray())
            }
            Uri.fromFile(file)
        }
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
