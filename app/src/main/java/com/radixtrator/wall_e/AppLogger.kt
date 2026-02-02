package com.radixtrator.wall_e

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Custom logger that writes to both logcat and a persistent file for debugging
 */
object AppLogger {
    
    private const val TAG = "WallE"
    private const val LOG_FILE_NAME = "wall_e_debug.log"
    private const val MAX_LOG_SIZE = 5 * 1024 * 1024 // 5MB
    
    private var logFile: File? = null
    private var isInitialized = false
    
    fun init(context: Context) {
        if (isInitialized) return
        
        try {
            logFile = File(context.cacheDir, LOG_FILE_NAME)
            isInitialized = true
            
            // Check file size and rotate if needed
            if (logFile?.exists() == true && logFile?.length() ?: 0 > MAX_LOG_SIZE) {
                logFile?.delete()
                logFile = File(context.cacheDir, LOG_FILE_NAME)
            }
            
            d("AppLogger initialized")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize AppLogger", e)
        }
    }
    
    fun d(message: String) {
        // Debug logs only go to logcat, not to file (to reduce spam)
        Log.d(TAG, message)
    }
    
    fun i(message: String) {
        log("I", message)
    }
    
    fun w(message: String) {
        log("W", message)
    }
    
    fun e(message: String, throwable: Throwable? = null) {
        log("E", message, throwable)
    }
    
    private fun log(level: String, message: String, throwable: Throwable? = null) {
        val timestamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        val logMessage = "[$timestamp] $level/$TAG: $message"
        
        // Log to logcat (skip D level as it's handled separately)
        when (level) {
            "I" -> Log.i(TAG, message)
            "W" -> Log.w(TAG, message)
            "E" -> if (throwable != null) Log.e(TAG, message, throwable) else Log.e(TAG, message)
        }
        
        // Log to file
        try {
            logFile?.let { file ->
                FileWriter(file, true).use { writer ->
                    writer.append(logMessage)
                    writer.append("\n")
                    
                    // Include stack trace if available
                    if (throwable != null) {
                        writer.append(Log.getStackTraceString(throwable))
                        writer.append("\n")
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write to log file", e)
        }
    }
    
    fun getLogFile(): File? = logFile
    
    fun clearLogs() {
        try {
            logFile?.delete()
            logFile?.createNewFile()
            d("Logs cleared")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clear logs", e)
        }
    }
}
