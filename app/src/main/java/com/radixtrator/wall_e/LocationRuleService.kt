package com.radixtrator.wall_e

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.radixtrator.wall_e.data.Album
import com.radixtrator.wall_e.data.LocationRule

class LocationRuleService : Service() {

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private lateinit var sharedPreferences: SharedPreferences
    private val gson = Gson()
    
    // Track which location rules are currently active (user is inside the zone)
    private val activeLocationRules = mutableSetOf<Long>()

    override fun onCreate() {
        super.onCreate()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        sharedPreferences = getSharedPreferences("location_rules_prefs", Context.MODE_PRIVATE)
        
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(locationResult: LocationResult) {
                locationResult.lastLocation?.let { location ->
                    checkLocationRules(location)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "onStartCommand called")
        createNotificationChannel()
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Location Rules Active")
            .setContentText("Monitoring your location to apply wallpaper rules.")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        startForeground(NOTIFICATION_ID, notification)
        startLocationUpdates()

        // Return START_STICKY so the service is restarted if killed
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        if (!hasLocationPermission()) {
            Log.e(TAG, "Location permission not granted")
            stopSelf()
            return
        }

        // Use a more passive approach to save battery but still be responsive
        val locationRequest = LocationRequest.Builder(
            Priority.PRIORITY_BALANCED_POWER_ACCURACY,
            UPDATE_INTERVAL_MS
        ).apply {
            setMinUpdateIntervalMillis(FASTEST_UPDATE_INTERVAL_MS)
            setMaxUpdateDelayMillis(UPDATE_INTERVAL_MS * 2)  // Allow batching
            setWaitForAccurateLocation(false)  // Don't wait for high accuracy
        }.build()

        try {
            fusedLocationClient.requestLocationUpdates(
                locationRequest,
                locationCallback,
                Looper.getMainLooper()
            )
            Log.d(TAG, "Location updates started successfully")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start location updates", e)
            stopSelf()
        }
    }

    private fun checkLocationRules(currentLocation: Location) {
        val locationRules = loadLocationRules().filter { it.isEnabled }  // Only check enabled rules
        
        if (locationRules.isEmpty()) {
            Log.d(TAG, "No enabled location rules to check")
            return
        }

        for (rule in locationRules) {
            val ruleLocation = Location("").apply {
                latitude = rule.latitude
                longitude = rule.longitude
            }

            val distance = currentLocation.distanceTo(ruleLocation)
            val isInsideZone = distance <= rule.radiusMeters
            val wasInsideZone = activeLocationRules.contains(rule.id)

            Log.d(TAG, "Rule '${rule.locationName}': distance=${distance.toInt()}m, radius=${rule.radiusMeters.toInt()}m, inside=$isInsideZone")

            when {
                // User just entered the zone
                isInsideZone && !wasInsideZone -> {
                    activeLocationRules.add(rule.id)
                    if (rule.triggerOnArrive) {
                        Log.d(TAG, "Triggering rule '${rule.locationName}' on ARRIVE")
                        activateAlbumsForRule(rule)
                    }
                }
                // User just left the zone
                !isInsideZone && wasInsideZone -> {
                    activeLocationRules.remove(rule.id)
                    if (!rule.triggerOnArrive) {
                        Log.d(TAG, "Triggering rule '${rule.locationName}' on LEAVE")
                        activateAlbumsForRule(rule)
                    }
                }
            }
        }
    }

    private fun activateAlbumsForRule(rule: LocationRule) {
        // Load all albums
        val albumsPrefs = getSharedPreferences("album_prefs", Context.MODE_PRIVATE)
        val albumsJson = albumsPrefs.getString("albums", null) ?: return
        
        val type = object : TypeToken<MutableList<Album>>() {}.type
        val allAlbums: MutableList<Album> = gson.fromJson(albumsJson, type)
        
        // Deactivate all albums first
        val updatedAlbums = allAlbums.map { album ->
            album.copy(isInSlideshow = rule.albumIds.contains(album.id))
        }
        
        // Save updated albums
        val updatedJson = gson.toJson(updatedAlbums)
        albumsPrefs.edit().putString("albums", updatedJson).apply()
        
        // Notify the WallpaperService to reload albums
        MyWallpaperService.notifyAlbumsChanged(this)
        
        // Update notification
        val activatedCount = rule.albumIds.size
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Location Rule Activated")
            .setContentText("'${rule.locationName}' - Activated $activatedCount album(s)")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.notify(RULE_TRIGGER_NOTIFICATION_ID, notification)
        
        Log.d(TAG, "Activated ${rule.albumIds.size} albums for rule '${rule.locationName}'")
    }

    private fun loadLocationRules(): List<LocationRule> {
        val rulesJson = sharedPreferences.getString("location_rules", null) ?: return emptyList()
        val type = object : TypeToken<MutableList<LocationRule>>() {}.type
        return gson.fromJson(rulesJson, type)
    }

    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val serviceChannel = NotificationChannel(
                CHANNEL_ID,
                "Location Rule Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Monitors your location for wallpaper rules"
            }
            
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(serviceChannel)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        fusedLocationClient.removeLocationUpdates(locationCallback)
        Log.d(TAG, "Service destroyed, location updates stopped")
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Log.d(TAG, "Task removed, but service should continue running")
        // Service will be restarted due to START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    companion object {
        private const val TAG = "LocationRuleService"
        private const val CHANNEL_ID = "LocationRuleServiceChannel"
        private const val NOTIFICATION_ID = 1
        private const val RULE_TRIGGER_NOTIFICATION_ID = 2
        private const val UPDATE_INTERVAL_MS = 60000L // 60 seconds (1 minute) - more battery friendly
        private const val FASTEST_UPDATE_INTERVAL_MS = 30000L // 30 seconds minimum
    }
}