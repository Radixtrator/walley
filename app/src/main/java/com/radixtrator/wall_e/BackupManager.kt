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
import com.google.gson.reflect.TypeToken
import com.radixtrator.wall_e.data.Album
import com.radixtrator.wall_e.data.BackupData
import com.radixtrator.wall_e.data.BackupSettings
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
            
            // Parse the JSON
            val backupData = try {
                gson.fromJson(json, BackupData::class.java)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to parse backup JSON", e)
                return RestoreResult.Error("Invalid backup file format")
            }
            
            // Check version compatibility
            if (backupData.version > BackupData.CURRENT_VERSION) {
                return RestoreResult.Error("Backup is from a newer app version")
            }
            
            // Restore all data
            restoreAlbums(context, backupData.albums)
            restoreLocationRules(context, backupData.locationRules)
            restoreTimeRules(context, backupData.timeRules)
            restoreSettings(context, backupData.settings)
            
            Log.d(TAG, "Backup restored successfully")
            AppLogger.i("Backup restored: ${backupData.albums.size} albums, ${backupData.locationRules.size} location rules, ${backupData.timeRules.size} time rules")
            
            return RestoreResult.Success(
                albumCount = backupData.albums.size,
                locationRuleCount = backupData.locationRules.size,
                timeRuleCount = backupData.timeRules.size
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to restore backup", e)
            AppLogger.e("Restore failed: ${e.message}")
            return RestoreResult.Error("Restore failed: ${e.message}")
        }
    }
    
    private fun gatherBackupData(context: Context): BackupData {
        val albumsPrefs = context.getSharedPreferences("album_prefs", Context.MODE_PRIVATE)
        val locationRulesPrefs = context.getSharedPreferences("location_rules_prefs", Context.MODE_PRIVATE)
        val timeRulesPrefs = context.getSharedPreferences("time_rules_prefs", Context.MODE_PRIVATE)
        val settingsPrefs = context.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
        
        // Load albums
        val albumsJson = albumsPrefs.getString("albums", null)
        val albums: List<Album> = if (albumsJson != null) {
            val type = object : TypeToken<List<Album>>() {}.type
            gson.fromJson(albumsJson, type)
        } else {
            emptyList()
        }
        
        // Load location rules
        val locationRulesJson = locationRulesPrefs.getString("location_rules", null)
        val locationRules: List<LocationRule> = if (locationRulesJson != null) {
            val type = object : TypeToken<List<LocationRule>>() {}.type
            gson.fromJson(locationRulesJson, type)
        } else {
            emptyList()
        }
        
        // Load time rules
        val timeRulesJson = timeRulesPrefs.getString("time_rules", null)
        val timeRules: List<TimeRule> = if (timeRulesJson != null) {
            val type = object : TypeToken<List<TimeRule>>() {}.type
            gson.fromJson(timeRulesJson, type)
        } else {
            emptyList()
        }
        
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
    
    private fun restoreAlbums(context: Context, albums: List<Album>) {
        val prefs = context.getSharedPreferences("album_prefs", Context.MODE_PRIVATE)
        val json = gson.toJson(albums)
        prefs.edit().putString("albums", json).apply()
        Log.d(TAG, "Restored ${albums.size} albums")
    }
    
    private fun restoreLocationRules(context: Context, rules: List<LocationRule>) {
        val prefs = context.getSharedPreferences("location_rules_prefs", Context.MODE_PRIVATE)
        val json = gson.toJson(rules)
        prefs.edit().putString("location_rules", json).apply()
        Log.d(TAG, "Restored ${rules.size} location rules")
    }
    
    private fun restoreTimeRules(context: Context, rules: List<TimeRule>) {
        val prefs = context.getSharedPreferences("time_rules_prefs", Context.MODE_PRIVATE)
        val json = gson.toJson(rules)
        prefs.edit().putString("time_rules", json).apply()
        Log.d(TAG, "Restored ${rules.size} time rules")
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
