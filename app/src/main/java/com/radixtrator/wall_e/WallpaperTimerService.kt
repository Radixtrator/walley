package com.radixtrator.wall_e

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import java.util.Timer
import java.util.TimerTask

/**
 * Simple Foreground Service for wallpaper timing.
 * Uses java.util.Timer which runs on a background thread to avoid ANR.
 */
class WallpaperTimerService : Service() {

    private var timer: Timer? = null
    private var intervalMs = 5 * 60 * 1000L // Default 5 minutes
    private var isTimerRunning = false
    
    override fun onCreate() {
        super.onCreate()
        try {
            Log.d(TAG, "WallpaperTimerService created")
            AppLogger.i("TimerService: onCreate")
            createNotificationChannel()
        } catch (e: Exception) {
            Log.e(TAG, "Error in onCreate", e)
            AppLogger.e("TimerService onCreate ERROR: ${e.message}")
        }
    }
    
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "onStartCommand: action=${intent?.action}")
        AppLogger.d("TimerService: onStartCommand action=${intent?.action}")
        
        try {
            when (intent?.action) {
                ACTION_START -> {
                    loadIntervalFromPrefs()
                    if (!isTimerRunning) {
                        startTimer()
                    } else {
                        Log.d(TAG, "Timer already running, ignoring START")
                        AppLogger.d("TimerService: timer already running, skipping start")
                    }
                }
                ACTION_STOP -> {
                    stopTimer()
                    WallpaperSwitchWorker.cancel(applicationContext)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                ACTION_RESTART -> {
                    loadIntervalFromPrefs()
                    restartTimer()
                }
                else -> {
                    // Null intent: system restarted the service after killing it (START_STICKY).
                    // Restart the timer with saved settings.
                    Log.w(TAG, "onStartCommand with null action (system restart), restarting timer")
                    AppLogger.w("TimerService: restarting after system kill")
                    loadIntervalFromPrefs()
                    startTimer()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in onStartCommand", e)
            AppLogger.e("TimerService onStartCommand ERROR: ${e.message}")
        }
        
        return START_STICKY
    }
    
    override fun onBind(intent: Intent?): IBinder? = null
    
    override fun onDestroy() {
        Log.d(TAG, "WallpaperTimerService destroyed")
        AppLogger.i("TimerService: onDestroy")
        stopTimer()
        super.onDestroy()
    }
    
    private fun loadIntervalFromPrefs() {
        val prefs = getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
        val intervalValue = prefs.getInt("interval_value", 5)
        val intervalUnit = prefs.getInt("interval_unit", 1) // 0=seconds, 1=minutes, 2=hours
        
        intervalMs = when (intervalUnit) {
            0 -> intervalValue * 1000L // seconds
            1 -> intervalValue * 60 * 1000L // minutes
            2 -> intervalValue * 60 * 60 * 1000L // hours
            else -> 5 * 60 * 1000L // default 5 minutes
        }
        
        val unitName = when (intervalUnit) { 0 -> "sec" 1 -> "min" 2 -> "hr" else -> "?" }
            AppLogger.d("TimerService: loaded interval = $intervalValue $unitName = ${intervalMs/1000/60} min total")
    }
    
    private fun startTimer() {
        // Cancel any existing timer first
        timer?.cancel()
        timer = null
        
        try {
            // Start as foreground service
            AppLogger.d("TimerService: starting foreground")
            startForeground(NOTIFICATION_ID, createNotification())
            
            // Create timer on background thread (non-daemon so it survives in the foreground service)
            AppLogger.d("TimerService: creating timer with interval ${intervalMs}ms (${intervalMs/1000/60} min)")
            timer = Timer("WallpaperTimer", false).apply {
                scheduleAtFixedRate(object : TimerTask() {
                    override fun run() {
                        try {
                            Log.d(TAG, "Timer tick! Sending wallpaper update broadcast")
                            AppLogger.i("TIMER TICK at ${java.text.SimpleDateFormat("HH:mm:ss").format(java.util.Date())}")
                            
                            // Send broadcast to trigger wallpaper update
                            val intent = Intent(MyWallpaperService.ACTION_UPDATE_WALLPAPER).apply {
                                setPackage(packageName)
                            }
                            sendBroadcast(intent)
                        } catch (e: Exception) {
                            Log.e(TAG, "Error in timer tick", e)
                            AppLogger.e("TimerService tick ERROR: ${e.message}")
                        }
                    }
                }, intervalMs, intervalMs) // First tick after interval, then repeat
            }
            isTimerRunning = true
            
            // Also schedule a WorkManager backup in case the foreground service is killed.
            // WorkManager survives Doze mode and process death.
            WallpaperSwitchWorker.scheduleNext(applicationContext)
            
            val nextTickTime = System.currentTimeMillis() + intervalMs
            AppLogger.d("TimerService: started, next tick at ${java.text.SimpleDateFormat("HH:mm:ss").format(java.util.Date(nextTickTime))}")
        } catch (e: Exception) {
            Log.e(TAG, "Error starting timer", e)
            AppLogger.e("TimerService startTimer ERROR: ${e.message}")
            isTimerRunning = false
        }
    }
    
    private fun stopTimer() {
        timer?.cancel()
        timer = null
        isTimerRunning = false
        Log.d(TAG, "Timer stopped")
    }
    
    private fun restartTimer() {
        stopTimer()
        startTimer()
        Log.d(TAG, "Timer restarted with interval ${intervalMs}ms")
            AppLogger.d("TimerService: restarted with interval ${intervalMs/1000/60} min")
    }
    
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Wallpaper Slideshow",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps wallpaper slideshow running"
                setShowBadge(false)
            }
            
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.createNotificationChannel(channel)
        }
    }
    
    private fun createNotification(): Notification {
        val openAppIntent = packageManager.getLaunchIntentForPackage(packageName)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        
        val intervalMinutes = intervalMs / 1000 / 60
        val intervalText = when {
            intervalMinutes >= 60 -> "${intervalMinutes / 60}h ${intervalMinutes % 60}m"
            intervalMinutes > 0 -> "${intervalMinutes}m"
            else -> "${intervalMs / 1000}s"
        }
        
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Wall-E Slideshow")
            .setContentText("Changing every $intervalText")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .build()
    }
    
    companion object {
        private const val TAG = "WallpaperTimerService"
        private const val CHANNEL_ID = "wallpaper_timer_channel"
        private const val NOTIFICATION_ID = 1001
        
        const val ACTION_START = "com.radixtrator.wall_e.TIMER_START"
        const val ACTION_STOP = "com.radixtrator.wall_e.TIMER_STOP"
        const val ACTION_RESTART = "com.radixtrator.wall_e.TIMER_RESTART"
        
        fun start(context: Context) {
            try {
                AppLogger.d("TimerService.start called")
                
                val intent = Intent(context, WallpaperTimerService::class.java).apply {
                    action = ACTION_START
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error starting service", e)
                AppLogger.e("TimerService.start ERROR: ${e.message}")
            }
        }
        
        fun stop(context: Context) {
            // Log the call stack to find out who is stopping the service
            val stackTrace = Thread.currentThread().stackTrace
            val caller = stackTrace.getOrNull(3)?.let { "${it.className}.${it.methodName}:${it.lineNumber}" } ?: "unknown"
            AppLogger.d("TimerService.stop called from: $caller")
            try {
                val intent = Intent(context, WallpaperTimerService::class.java).apply {
                    action = ACTION_STOP
                }
                context.startService(intent)
            } catch (e: Exception) {
                Log.e(TAG, "Error stopping service", e)
                AppLogger.e("TimerService.stop ERROR: ${e.message}")
            }
        }
        
        fun restart(context: Context) {
            AppLogger.d("TimerService.restart called")
            try {
                val intent = Intent(context, WallpaperTimerService::class.java).apply {
                    action = ACTION_RESTART
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error restarting service", e)
                AppLogger.e("TimerService.restart ERROR: ${e.message}")
            }
        }
    }
}
