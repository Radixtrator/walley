package com.radixtrator.wall_e

import android.animation.ValueAnimator
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.animation.AccelerateDecelerateInterpolator
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.radixtrator.wall_e.data.Album
import java.io.IOException

class MyWallpaperService : WallpaperService() {

    companion object {
        const val ACTION_UPDATE_WALLPAPER = "com.radixtrator.wall_e.UPDATE_WALLPAPER"
        const val ACTION_ALBUMS_CHANGED = "com.radixtrator.wall_e.ALBUMS_CHANGED"
        
        // Shared state across all engines (for foldable devices with multiple screens)
        private var sharedCurrentImageUri: String? = null
        private val engines = mutableListOf<MyWallpaperEngine>()
        
        // Keep handler for UI updates and short delays, but use AlarmManager for main timer
        private val sharedHandler = Handler(Looper.getMainLooper())
        
        // Global broadcast receiver to handle alarms even when engines are sleeping
        private var globalReceiver: BroadcastReceiver? = null
        private var isGlobalReceiverRegistered = false
        
        /**
         * Helper to notify the WallpaperService that albums have changed.
         * Call this from TimeRuleWorker, LocationRuleService, GeofenceBroadcastReceiver, etc.
         */
        fun notifyAlbumsChanged(context: Context) {
            val intent = Intent(ACTION_ALBUMS_CHANGED).apply {
                setPackage(context.packageName)
            }
            context.sendBroadcast(intent)
            Log.d("WallE", "Sent ALBUMS_CHANGED broadcast")
        }
    }

    override fun onCreateEngine(): Engine {
        return MyWallpaperEngine()
    }

    private inner class MyWallpaperEngine : Engine() {

        private var currentDrawable: Drawable? = null
        private var cachedBlurredBitmap: Bitmap? = null
        private val handler = Handler(Looper.getMainLooper())
        private var slideshowImages = mutableListOf<String>()
        private var shuffledQueue = mutableListOf<String>() // For random order without repeats
        private var currentImageIndex = 0
        private var slideshowInterval = 30000L // Default 30 seconds
        private var randomOrder = false
        private var isVisible = true
        private var doubleTapEnabled = true
        private var blurLockscreen = false
        private var blurStrength = 25f
        private lateinit var settingsPrefs: SharedPreferences
        private lateinit var albumPrefs: SharedPreferences
        private lateinit var alarmManager: AlarmManager
        private var pendingIntent: PendingIntent? = null
        private var isKeyguardGoingAway = false // Track when unlocking
        private var drawRetryCount = 0 // Track canvas lock retry attempts
        private val maxDrawRetries = 5 // Maximum retry attempts for canvas lock
        private var isSurfaceValid = false // Track if surface is still valid
        
        // Double tap detection using GestureDetector (lazy to ensure context is available)
        private val gestureDetector by lazy {
            GestureDetector(this@MyWallpaperService, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    if (doubleTapEnabled) {
                        skipToNextWallpaper()
                        return true
                    }
                    return false
                }
            })
        }
        
        // Screen state receiver for blur detection (per-engine)
        private val screenStateReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        // Screen turning off - reset unlock flag
                        isKeyguardGoingAway = false
                        Log.d("WallE", "Screen state changed: ${intent.action}, currentDrawable=${currentDrawable != null}")
                        
                        // If drawable is null, try to recover it
                        if (currentDrawable == null) {
                            Log.w("WallE", "Drawable is null on SCREEN_OFF, attempting to reload...")
                            val currentUri = settingsPrefs.getString("current_wallpaper_uri", null)
                            if (currentUri != null) {
                                currentDrawable = loadDrawableFromUri(currentUri)
                            } else if (sharedCurrentImageUri != null) {
                                syncFromSharedState()
                            }
                        }
                        
                        // Clear cached blur to force regeneration with new state
                        cachedBlurredBitmap?.recycle()
                        cachedBlurredBitmap = null
                        // Multiple redraws with delays to catch keyguard state changes
                        drawFrame() // Immediate
                        handler.postDelayed({ drawFrame() }, 100)
                        handler.postDelayed({ drawFrame() }, 300)
                        handler.postDelayed({ drawFrame() }, 500)
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        // Screen on - don't reset flag yet, wait for unlock confirmation
                        Log.d("WallE", "Screen state changed: ${intent.action}, currentDrawable=${currentDrawable != null}")
                        
                        // If drawable is null, try to recover it
                        if (currentDrawable == null) {
                            Log.w("WallE", "Drawable is null on SCREEN_ON, attempting to reload...")
                            val currentUri = settingsPrefs.getString("current_wallpaper_uri", null)
                            if (currentUri != null) {
                                currentDrawable = loadDrawableFromUri(currentUri)
                            } else if (sharedCurrentImageUri != null) {
                                syncFromSharedState()
                            }
                        }
                        
                        cachedBlurredBitmap?.recycle()
                        cachedBlurredBitmap = null
                        drawFrame()
                        handler.postDelayed({ drawFrame() }, 100)
                        handler.postDelayed({ drawFrame() }, 300)
                        handler.postDelayed({ drawFrame() }, 500)
                    }
                    Intent.ACTION_USER_PRESENT -> {
                        // User unlocked - keep isKeyguardGoingAway true
                        Log.d("WallE", "Screen state changed: ${intent.action} (user unlocked), currentDrawable=${currentDrawable != null}")
                        cachedBlurredBitmap?.recycle()
                        cachedBlurredBitmap = null
                        drawFrame()
                        handler.postDelayed({ drawFrame() }, 100)
                        handler.postDelayed({ drawFrame() }, 300)
                        handler.postDelayed({ drawFrame() }, 500)
                    }
                }
            }
        }
        
        private val settingsPrefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                "interval_value", "interval_unit", "random_order", "double_tap_enabled", "blur_lockscreen", "blur_strength" -> {
                    // Settings changed, reload and restart slideshow
                    pendingIntent?.let { alarmManager.cancel(it) }
                    loadSettings()
                    
                    // Clear cached blur if strength changed
                    if (key == "blur_strength" || key == "blur_lockscreen") {
                        cachedBlurredBitmap?.recycle()
                        cachedBlurredBitmap = null
                    }
                    
                    // Redraw to apply blur changes
                    drawFrame()
                    
                    // Reset shuffled queue when random order changes
                    if (randomOrder && slideshowImages.isNotEmpty()) {
                        shuffledQueue.clear()
                        shuffledQueue.addAll(slideshowImages)
                        shuffledQueue.shuffle()
                    } else {
                        shuffledQueue.clear()
                        currentImageIndex = 0
                    }
                    
                    scheduleNextUpdate()
                }
            }
        }
        
        private val albumPrefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "albums") {
                // Albums changed (added, deleted, or slideshow toggled), reload images
                Log.d("WallE", "albumPrefsListener: albums changed, reloading...")
                pendingIntent?.let { alarmManager.cancel(it) }
                loadSlideshowImages()
                
                if (slideshowImages.isNotEmpty()) {
                    currentImageIndex = 0
                    
                    // Reset shuffled queue for random mode
                    if (randomOrder) {
                        shuffledQueue.clear()
                        shuffledQueue.addAll(slideshowImages)
                        shuffledQueue.shuffle()
                    } else {
                        shuffledQueue.clear()
                    }
                    
                    val newDrawable = loadDrawableFromUri(getNextImage())
                    if (newDrawable != null) {
                        currentDrawable = newDrawable
                        drawFrame()
                    } else {
                        Log.e("WallE", "Failed to load initial drawable, keeping current")
                    }
                    scheduleNextUpdate()
                    Log.d("WallE", "albumPrefsListener: ${slideshowImages.size} images, timer rescheduled")
                } else {
                    Log.w("WallE", "albumPrefsListener: No images after reload - slideshow paused")
                }
            }
        }

        // Called by the shared timer runnable
        fun executeScheduledUpdate() {
            Log.d("WallE", "executeScheduledUpdate called - images count: ${slideshowImages.size}")
            
            // Health check: ensure current drawable is still valid before proceeding
            val drawableNeedsRecovery = currentDrawable == null || 
                (currentDrawable is BitmapDrawable && 
                 (currentDrawable as BitmapDrawable).bitmap?.isRecycled == true)
            
            if (drawableNeedsRecovery) {
                Log.w("WallE", "executeScheduledUpdate: drawable needs recovery before continuing")
                AppLogger.w("Scheduled update: drawable invalid, recovering first")
                
                // Try to recover the current wallpaper
                val savedUri = settingsPrefs.getString("current_wallpaper_uri", null)
                if (savedUri != null) {
                    val reloadedDrawable = loadDrawableFromUri(savedUri)
                    if (reloadedDrawable != null) {
                        currentDrawable = reloadedDrawable
                        Log.d("WallE", "executeScheduledUpdate: recovered drawable")
                        // Draw the recovered drawable before proceeding
                        drawFrame()
                    }
                }
            }
            
            if (slideshowImages.isNotEmpty()) {
                // Try to load the next wallpaper, with retry logic
                var attempts = 0
                val maxAttempts = 3 // Try up to 3 images before giving up
                var newDrawable: Drawable? = null
                var nextImageUri: String? = null
                
                while (attempts < maxAttempts && newDrawable == null) {
                    nextImageUri = getNextImage()
                    Log.d("WallE", "Attempting to load image (attempt ${attempts + 1}/$maxAttempts): $nextImageUri")
                    newDrawable = loadDrawableFromUri(nextImageUri)
                    
                    if (newDrawable == null) {
                        Log.e("WallE", "Failed to load drawable for: $nextImageUri, trying next image...")
                        attempts++
                    }
                }
                
                if (newDrawable != null && nextImageUri != null) {
                    sharedCurrentImageUri = nextImageUri // Update shared state
                    startTransition(newDrawable, nextImageUri)
                    Log.d("WallE", "Successfully loaded and transitioned to: $nextImageUri")
                    AppLogger.i("Auto-switched to: $nextImageUri")
                    
                    // Save the last switch timestamp
                    settingsPrefs.edit()
                        .putLong("last_switch_time", System.currentTimeMillis())
                        .apply()
                } else {
                    Log.e("WallE", "Failed to load any drawable after $maxAttempts attempts, keeping current wallpaper")
                    AppLogger.w("Failed to load new wallpaper after $maxAttempts attempts")
                }
                
                // Restart the timer after wallpaper change animation is complete
                scheduleNextUpdate()
            } else {
                Log.w("WallE", "executeScheduledUpdate: No images in slideshow, reloading...")
                // Try reloading the slideshow images - they might have been cleared temporarily
                loadSlideshowImages()
                if (slideshowImages.isNotEmpty()) {
                    Log.d("WallE", "executeScheduledUpdate: Found ${slideshowImages.size} images after reload")
                    // Schedule next update to try again
                    scheduleNextUpdate()
                } else {
                    Log.w("WallE", "executeScheduledUpdate: Still no images after reload")
                }
            }
        }
        
        /**
         * Called when albums are changed by a rule (time rule or location rule).
         * Reloads the slideshow images and switches to the first image of the new album set.
         */
        fun reloadAlbumsFromRule() {
            Log.d("WallE", "reloadAlbumsFromRule called")
            AppLogger.i("Reloading albums from rule trigger")
            
            // Cancel current alarm
            pendingIntent?.let { alarmManager.cancel(it) }
            
            // Reload the slideshow images from the updated albums
            loadSlideshowImages()
            
            if (slideshowImages.isNotEmpty()) {
                Log.d("WallE", "Rule triggered: ${slideshowImages.size} images in new slideshow")
                currentImageIndex = 0
                
                // Reset shuffled queue for random mode
                if (randomOrder) {
                    shuffledQueue.clear()
                    shuffledQueue.addAll(slideshowImages)
                    shuffledQueue.shuffle()
                } else {
                    shuffledQueue.clear()
                }
                
                // Load and display the first image from the new album set
                val firstImageUri = getNextImage()
                val newDrawable = loadDrawableFromUri(firstImageUri)
                
                if (newDrawable != null) {
                    sharedCurrentImageUri = firstImageUri
                    startTransition(newDrawable, firstImageUri)
                    Log.d("WallE", "Rule applied: switched to $firstImageUri")
                    AppLogger.i("Rule applied: switched to new album")
                } else {
                    Log.e("WallE", "Failed to load first image from rule: $firstImageUri")
                    AppLogger.e("Failed to load image after rule trigger")
                }
                
                // Restart the slideshow timer
                scheduleNextUpdate()
            } else {
                Log.w("WallE", "reloadAlbumsFromRule: No images after rule trigger")
                AppLogger.w("Rule triggered but no images in slideshow")
            }
        }
        
        private fun scheduleNextUpdate() {
            // Cancel any existing alarm
            pendingIntent?.let { alarmManager.cancel(it) }
            
            Log.d("WallE", "scheduleNextUpdate: slideshowImages.size=${slideshowImages.size}, interval=${slideshowInterval}ms")
            
            // Always schedule a fresh alarm if we have images
            if (slideshowImages.isNotEmpty()) {
                // Create intent for the global broadcast receiver
                val intent = Intent(ACTION_UPDATE_WALLPAPER).apply {
                    setPackage(applicationContext.packageName)
                }
                
                pendingIntent = PendingIntent.getBroadcast(
                    applicationContext,
                    0,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                
                // Schedule alarm using elapsed realtime (continues counting during sleep)
                val triggerTime = SystemClock.elapsedRealtime() + slideshowInterval
                
                // Check if we can use exact alarms (Android 12+ requires permission)
                val canScheduleExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    alarmManager.canScheduleExactAlarms()
                } else {
                    true
                }
                
                if (canScheduleExact) {
                    // Use setExactAndAllowWhileIdle for battery-efficient exact timing
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        triggerTime,
                        pendingIntent!!
                    )
                    Log.d("WallE", "Scheduled EXACT alarm in ${slideshowInterval}ms (${slideshowInterval/1000}s)")
                    AppLogger.i("Scheduled exact alarm in ${slideshowInterval/1000}s")
                } else {
                    // Fall back to inexact alarm if permission not granted
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        triggerTime,
                        pendingIntent!!
                    )
                    Log.w("WallE", "Exact alarm permission not granted, using inexact alarm in ${slideshowInterval}ms")
                    AppLogger.w("Using inexact alarm (permission not granted) - may be delayed")
                }
            } else {
                Log.w("WallE", "scheduleNextUpdate: No images in slideshow, timer NOT scheduled")
            }
        }
        
        private fun startTransition(newDrawable: Drawable, imageUri: String) {
            Log.d("WallE", "Starting transition to: $imageUri")
            
            // Set the new wallpaper
            currentDrawable = newDrawable
            
            // Save current wallpaper URI to SharedPreferences
            settingsPrefs.edit().putString("current_wallpaper_uri", imageUri).apply()
            
            // Clear cached blur when wallpaper changes
            cachedBlurredBitmap?.recycle()
            cachedBlurredBitmap = null
            
            // Add a small delay before drawing to ensure surface is ready
            // This prevents black screens that occurred when animation was removed
            handler.postDelayed({
                // Always draw during transition, regardless of visibility
                // The visibility check was causing black screens when switching
                // while the wallpaper wasn't actively visible
                Log.d("WallE", "Drawing new wallpaper (isVisible=$isVisible)")
                AppLogger.i("Drawing transition - isVisible=$isVisible")
                drawFrame()
                
                // Multiple additional draws to ensure the wallpaper renders
                handler.postDelayed({ drawFrame() }, 100)
                handler.postDelayed({ drawFrame() }, 300)
                handler.postDelayed({ drawFrame() }, 600)
                handler.postDelayed({ drawFrame() }, 1000)
                
                // Sync with all other engines (for multi-screen support)
                syncTransitionToOtherEngines()
            }, 100) // Increased to 100ms for more stability
        }
        
        private fun syncTransitionToOtherEngines() {
            // Only sync if there are multiple screens (foldable device)
            if (engines.size <= 1) return
            
            synchronized(engines) {
                // Notify all other engines to sync
                engines.forEach { engine ->
                    if (engine != this) {
                        engine.syncFromSharedState()
                    }
                }
            }
        }
        
        private fun syncFromSharedState() {
            if (sharedCurrentImageUri != null) {
                val newDrawable = loadDrawableFromUri(sharedCurrentImageUri!!)
                
                if (newDrawable != null) {
                    currentDrawable = newDrawable
                    
                    // Also persist to preferences for recovery on service restart
                    settingsPrefs.edit().putString("current_wallpaper_uri", sharedCurrentImageUri).apply()
                    
                    if (isVisible) {
                        drawFrame()
                    }
                } else {
                    Log.e("WallE", "Failed to sync drawable from shared state: $sharedCurrentImageUri")
                }
            }
        }
        
        private fun getNextImage(): String {
            if (randomOrder) {
                // Random order: use shuffled queue
                if (shuffledQueue.isEmpty()) {
                    // Reshuffle when we've shown all images
                    shuffledQueue.addAll(slideshowImages)
                    shuffledQueue.shuffle()
                }
                return shuffledQueue.removeAt(0)
            } else {
                // Sequential order: cycle through normally
                currentImageIndex = (currentImageIndex + 1) % slideshowImages.size
                return slideshowImages[currentImageIndex]
            }
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            
            // Mark surface as valid
            isSurfaceValid = true
            
            // Initialize app logger
            AppLogger.init(this@MyWallpaperService)
            AppLogger.i("WallpaperEngine surface created")
            
            // Register this engine for multi-screen sync
            synchronized(engines) {
                engines.add(this)
            }
            
            // Initialize AlarmManager
            alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            
            // Register global receiver only once (shared across all engines)
            synchronized(MyWallpaperService::class.java) {
                if (globalReceiver == null) {
                    globalReceiver = object : BroadcastReceiver() {
                        override fun onReceive(context: Context?, intent: Intent?) {
                            when (intent?.action) {
                                ACTION_UPDATE_WALLPAPER -> {
                                    Log.d("WallE", "Global receiver: AlarmManager triggered wallpaper update")
                                    // Trigger update on any active engine
                                    synchronized(engines) {
                                        engines.firstOrNull()?.executeScheduledUpdate()
                                    }
                                }
                                ACTION_ALBUMS_CHANGED -> {
                                    Log.d("WallE", "Global receiver: Albums changed (rule triggered)")
                                    // Reload albums and restart slideshow on any active engine
                                    synchronized(engines) {
                                        engines.firstOrNull()?.reloadAlbumsFromRule()
                                    }
                                }
                            }
                        }
                    }
                }
                
                if (!isGlobalReceiverRegistered) {
                    val updateFilter = IntentFilter().apply {
                        addAction(ACTION_UPDATE_WALLPAPER)
                        addAction(ACTION_ALBUMS_CHANGED)
                    }
                    applicationContext.registerReceiver(globalReceiver, updateFilter, Context.RECEIVER_NOT_EXPORTED)
                    isGlobalReceiverRegistered = true
                    Log.d("WallE", "Global receiver registered for UPDATE_WALLPAPER and ALBUMS_CHANGED")
                }
            }
            
            // Register screen state receiver (per-engine, for blur state)
            val screenFilter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            registerReceiver(screenStateReceiver, screenFilter, Context.RECEIVER_NOT_EXPORTED)
            
            settingsPrefs = getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
            albumPrefs = getSharedPreferences("album_prefs", Context.MODE_PRIVATE)
            
            settingsPrefs.registerOnSharedPreferenceChangeListener(settingsPrefsListener)
            albumPrefs.registerOnSharedPreferenceChangeListener(albumPrefsListener)
            
            loadSettings()
            loadSlideshowImages()
            
            // Check if there's already a shared state (another screen is active)
            if (sharedCurrentImageUri != null && slideshowImages.isNotEmpty()) {
                // Sync with existing wallpaper on other screen
                val newDrawable = loadDrawableFromUri(sharedCurrentImageUri!!)
                if (newDrawable != null) {
                    currentDrawable = newDrawable
                    drawFrame()
                } else {
                    Log.e("WallE", "Failed to load shared wallpaper on surface created, using first image")
                    val firstImageUri = getNextImage()
                    val firstDrawable = loadDrawableFromUri(firstImageUri)
                    if (firstDrawable != null) {
                        currentDrawable = firstDrawable
                        sharedCurrentImageUri = firstImageUri
                        drawFrame()
                    }
                }
                // Start timer if this is the first engine OR if no timer is currently running
                scheduleNextUpdate()
            } else if (slideshowImages.isNotEmpty()) {
                // First screen initialization
                currentImageIndex = 0
                // Initialize shuffled queue for random mode
                if (randomOrder) {
                    shuffledQueue.clear()
                    shuffledQueue.addAll(slideshowImages)
                    shuffledQueue.shuffle()
                }
                val nextImageUri = getNextImage()
                sharedCurrentImageUri = nextImageUri
                val newDrawable = loadDrawableFromUri(nextImageUri)
                
                if (newDrawable != null) {
                    currentDrawable = newDrawable
                    
                    // Save initial wallpaper URI
                    settingsPrefs.edit().putString("current_wallpaper_uri", nextImageUri).apply()
                    
                    drawFrame()
                } else {
                    Log.e("WallE", "Failed to load first image: $nextImageUri")
                }
                
                // Start the slideshow (only first engine)
                scheduleNextUpdate()
            }
        }

        private fun loadSettings() {
            val sharedPreferences = getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
            val intervalValue = sharedPreferences.getInt("interval_value", 5)
            val intervalUnit = sharedPreferences.getInt("interval_unit", 1) // 0=seconds, 1=minutes, 2=hours
            randomOrder = sharedPreferences.getBoolean("random_order", false)
            doubleTapEnabled = sharedPreferences.getBoolean("double_tap_enabled", true)
            blurLockscreen = sharedPreferences.getBoolean("blur_lockscreen", false)
            blurStrength = sharedPreferences.getInt("blur_strength", 50).toFloat()
            
            // Convert to milliseconds
            slideshowInterval = when (intervalUnit) {
                0 -> intervalValue * 1000L // seconds
                1 -> intervalValue * 60 * 1000L // minutes
                2 -> intervalValue * 60 * 60 * 1000L // hours
                else -> 30000L // default 30 seconds
            }
        }

        private fun loadSlideshowImages() {
            slideshowImages.clear()
            val albums = loadAlbums()
            
            // Collect all images from albums marked for slideshow
            for (album in albums) {
                if (album.isInSlideshow && album.imageUris.isNotEmpty()) {
                    slideshowImages.addAll(album.imageUris)
                }
            }
            
            // Don't shuffle here - let the shuffle deck handle it in getNextImage
            // Reset shuffle queue to force reshuffle
            if (randomOrder) {
                shuffledQueue.clear()
            }
        }

        private fun loadDrawableFromUri(uriString: String): Drawable? {
            return try {
                val uri = Uri.parse(uriString)
                
                // Get target dimensions (screen size)
                var targetWidth: Int
                var targetHeight: Int
                
                try {
                    val holder = surfaceHolder
                    val surfaceFrame = holder.surfaceFrame
                    targetWidth = surfaceFrame.width()
                    targetHeight = surfaceFrame.height()
                } catch (e: Exception) {
                    // Fallback to display metrics if surfaceHolder not ready
                    val displayMetrics = resources.displayMetrics
                    targetWidth = displayMetrics.widthPixels
                    targetHeight = displayMetrics.heightPixels
                }
                
                // Read the entire stream into a byte array first (prevents race condition)
                val imageBytes = contentResolver.openInputStream(uri)?.use { stream ->
                    stream.readBytes()
                } ?: run {
                    Log.e("WallE", "Failed to open input stream for: $uriString")
                    return null
                }
                
                // First, decode just the image bounds (not the full image)
                val options = BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
                BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, options)
                
                // Calculate inSampleSize to load a smaller version
                options.inSampleSize = calculateInSampleSize(
                    options.outWidth,
                    options.outHeight,
                    targetWidth,
                    targetHeight
                )
                
                // Now decode the actual bitmap at reduced size
                options.inJustDecodeBounds = false
                val bitmap = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, options)
                
                if (bitmap == null) {
                    Log.e("WallE", "Failed to decode bitmap from: $uriString")
                    return null
                }
                
                BitmapDrawable(resources, bitmap)
            } catch (e: IOException) {
                Log.e("WallE", "IOException loading image: $uriString", e)
                null
            } catch (e: OutOfMemoryError) {
                Log.e("WallE", "OutOfMemoryError loading image: $uriString", e)
                // Try to free memory
                cachedBlurredBitmap?.recycle()
                cachedBlurredBitmap = null
                System.gc()
                null
            } catch (e: Exception) {
                Log.e("WallE", "Unexpected error loading image: $uriString", e)
                null
            }
        }
        
        private fun calculateInSampleSize(
            imageWidth: Int,
            imageHeight: Int,
            targetWidth: Int,
            targetHeight: Int
        ): Int {
            // Calculate the largest inSampleSize that keeps dimensions larger than target
            var inSampleSize = 1
            
            if (imageHeight > targetHeight || imageWidth > targetWidth) {
                val halfHeight = imageHeight / 2
                val halfWidth = imageWidth / 2
                
                // Calculate the largest power of 2 that keeps dimensions >= target
                while ((halfHeight / inSampleSize) >= targetHeight &&
                       (halfWidth / inSampleSize) >= targetWidth) {
                    inSampleSize *= 2
                }
            }
            
            return inSampleSize
        }

        private fun calculateCenterCropBounds(drawable: Drawable, canvasWidth: Int, canvasHeight: Int): Rect {
            val drawableWidth = drawable.intrinsicWidth
            val drawableHeight = drawable.intrinsicHeight
            
            if (drawableWidth <= 0 || drawableHeight <= 0) {
                // Fallback to stretch if dimensions are invalid
                return Rect(0, 0, canvasWidth, canvasHeight)
            }
            
            val canvasRatio = canvasWidth.toFloat() / canvasHeight.toFloat()
            val imageRatio = drawableWidth.toFloat() / drawableHeight.toFloat()
            
            val bounds: Rect
            if (imageRatio > canvasRatio) {
                // Image is wider than canvas - fit height and center horizontally
                val scaledWidth = (canvasHeight * imageRatio).toInt()
                val offsetX = (canvasWidth - scaledWidth) / 2
                bounds = Rect(offsetX, 0, offsetX + scaledWidth, canvasHeight)
            } else {
                // Image is taller than canvas - fit width and anchor at top (center horizontally)
                val scaledHeight = (canvasWidth / imageRatio).toInt()
                bounds = Rect(0, 0, canvasWidth, scaledHeight)
            }
            
            return bounds
        }

        private fun drawFrame() {
            // Safety check - don't draw if surface is no longer valid
            if (!isSurfaceValid) {
                Log.w("WallE", "drawFrame called but surface is invalid, skipping")
                return
            }
            
            // Recovery check - if drawable is null or recycled, try to reload it
            val needsRecovery = currentDrawable == null || 
                (currentDrawable is BitmapDrawable && 
                 (currentDrawable as BitmapDrawable).bitmap?.isRecycled == true)
            
            if (needsRecovery) {
                Log.w("WallE", "drawFrame: drawable is null or recycled, attempting recovery...")
                AppLogger.w("drawFrame: attempting drawable recovery")
                
                // Try to reload from saved URI first
                val savedUri = settingsPrefs.getString("current_wallpaper_uri", null)
                if (savedUri != null) {
                    val reloadedDrawable = loadDrawableFromUri(savedUri)
                    if (reloadedDrawable != null) {
                        currentDrawable = reloadedDrawable
                        Log.d("WallE", "drawFrame: recovered drawable from saved URI: $savedUri")
                        AppLogger.i("drawFrame: recovered drawable successfully")
                    }
                }
                
                // If still null, try shared state
                if (currentDrawable == null && sharedCurrentImageUri != null) {
                    val reloadedDrawable = loadDrawableFromUri(sharedCurrentImageUri!!)
                    if (reloadedDrawable != null) {
                        currentDrawable = reloadedDrawable
                        Log.d("WallE", "drawFrame: recovered drawable from shared state")
                    }
                }
                
                // If still null after recovery attempts, try first slideshow image
                if (currentDrawable == null && slideshowImages.isNotEmpty()) {
                    val firstImage = slideshowImages.firstOrNull()
                    if (firstImage != null) {
                        val reloadedDrawable = loadDrawableFromUri(firstImage)
                        if (reloadedDrawable != null) {
                            currentDrawable = reloadedDrawable
                            sharedCurrentImageUri = firstImage
                            settingsPrefs.edit().putString("current_wallpaper_uri", firstImage).apply()
                            Log.d("WallE", "drawFrame: recovered using first slideshow image")
                            AppLogger.i("drawFrame: recovered using first slideshow image")
                        }
                    }
                }
                
                // Final check - if still null, can't draw
                if (currentDrawable == null) {
                    Log.e("WallE", "drawFrame: recovery failed, cannot draw")
                    AppLogger.e("drawFrame: all recovery attempts failed")
                    return
                }
            }
            
            val holder = surfaceHolder
            var canvas: Canvas? = null
            try {
                canvas = holder.lockCanvas()
                if (canvas != null) {
                    // Successfully locked canvas - reset retry counter
                    drawRetryCount = 0
                    
                    if (currentDrawable != null) {
                        // Draw current wallpaper at full opacity with center-crop
                        val bounds = calculateCenterCropBounds(currentDrawable!!, canvas.width, canvas.height)
                        currentDrawable?.bounds = bounds
                        currentDrawable?.alpha = 255
                        
                        // Inverted logic: blur by default when setting is on, only show sharp when unlocked
                        val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
                        val isKeyguardLocked = keyguardManager?.isKeyguardLocked ?: false
                        val isInteractive = powerManager?.isInteractive ?: true
                        
                        // Check if device is truly secure-locked (requires unlock)
                        val isDeviceSecure = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            keyguardManager?.isDeviceSecure ?: false
                        } else {
                            keyguardManager?.isKeyguardSecure ?: false
                        }
                        
                        // If keyguard is going away, treat as unlocked
                        val effectiveKeyguardLocked = if (isKeyguardGoingAway) {
                            false
                        } else {
                            isKeyguardLocked
                        }
                        
                        // Blur if setting is on AND (keyguard locked OR screen not interactive)
                        // This should blur on both AOD (not interactive) and lock screen (interactive but locked)
                        val shouldBlur = blurLockscreen && (effectiveKeyguardLocked || !isInteractive)
                        
                        Log.d("WallE", "=== BLUR STATE ===")
                        Log.d("WallE", "blurSetting=$blurLockscreen")
                        Log.d("WallE", "isKeyguardLocked=$isKeyguardLocked")
                        Log.d("WallE", "isKeyguardGoingAway=$isKeyguardGoingAway")
                        Log.d("WallE", "effectiveKeyguardLocked=$effectiveKeyguardLocked")
                        Log.d("WallE", "isDeviceSecure=$isDeviceSecure")
                        Log.d("WallE", "isInteractive=$isInteractive")
                        Log.d("WallE", "shouldBlur=$shouldBlur")
                        Log.d("WallE", "cachedBlur exists=${cachedBlurredBitmap != null}")
                        Log.d("WallE", "==================")
                        
                        if (shouldBlur && currentDrawable is BitmapDrawable) {
                            // Apply blur effect - use cached version if available
                            Log.d("WallE", "Applying blur with strength=$blurStrength...")
                            val sourceBitmap = (currentDrawable as BitmapDrawable).bitmap
                            
                            // Check if source bitmap is still valid
                            if (sourceBitmap == null || sourceBitmap.isRecycled) {
                                Log.w("WallE", "Source bitmap is null or recycled, cannot blur - drawing unblurred")
                                currentDrawable?.draw(canvas)
                            } else {
                                // Also check if cached blur is still valid
                                if (cachedBlurredBitmap == null || cachedBlurredBitmap?.isRecycled == true) {
                                    cachedBlurredBitmap = applyBlur(sourceBitmap, blurStrength)
                                }
                                
                                if (cachedBlurredBitmap != null && cachedBlurredBitmap?.isRecycled == false) {
                                    val blurredDrawable = BitmapDrawable(resources, cachedBlurredBitmap)
                                    blurredDrawable.bounds = bounds
                                    blurredDrawable.draw(canvas)
                                    Log.d("WallE", "Blur applied!")
                                } else {
                                    // Fallback to unblurred if blur failed
                                    currentDrawable?.draw(canvas)
                                }
                            }
                        } else {
                            // Clear cached blur when not needed (unlocked state)
                            if (cachedBlurredBitmap != null) {
                                cachedBlurredBitmap?.recycle()
                                cachedBlurredBitmap = null
                                Log.d("WallE", "Cleared cached blur (unlocked)")
                            }
                            currentDrawable?.draw(canvas)
                        }
                    }
                }
            } finally {
                if (canvas != null) {
                    holder.unlockCanvasAndPost(canvas)
                } else {
                    // Canvas lock failed - surface not ready
                    drawRetryCount++
                    if (drawRetryCount <= maxDrawRetries) {
                        Log.w("WallE", "lockCanvas() returned null (attempt $drawRetryCount/$maxDrawRetries) - retrying")
                        AppLogger.w("Failed to lock canvas (attempt $drawRetryCount/$maxDrawRetries) - retrying in 200ms")
                        // Retry drawing after a short delay
                        handler.postDelayed({ drawFrame() }, 200)
                    } else {
                        Log.e("WallE", "Failed to lock canvas after $maxDrawRetries attempts - giving up")
                        AppLogger.e("Failed to lock canvas after $maxDrawRetries attempts")
                        drawRetryCount = 0 // Reset for next time
                    }
                }
            }
        }

        private fun isDeviceLocked(): Boolean {
            val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            
            // Invert the logic: return true (blur) unless we're definitely unlocked
            // This ensures blur works on AOD, lock screen, and any uncertain states
            val isUnlocked = !keyguardManager.isKeyguardLocked
            
            Log.d("WallE", "isDeviceLocked: isKeyguardLocked=${keyguardManager.isKeyguardLocked}, returning shouldBlur=${!isUnlocked}")
            
            // Return true to blur unless definitely unlocked
            return !isUnlocked
        }

        private fun applyBlur(bitmap: Bitmap, radius: Float): Bitmap {
            // Use modern BlurUtils - RenderEffect on API 31+, StackBlur for older devices
            return BlurUtils.applyBlur(this@MyWallpaperService, bitmap, radius)
        }

        private fun loadAlbums(): List<Album> {
            val sharedPreferences = getSharedPreferences("album_prefs", Context.MODE_PRIVATE)
            val gson = Gson()
            val albumsJson = sharedPreferences.getString("albums", null)
            return if (albumsJson != null) {
                val type = object : TypeToken<MutableList<Album>>() {}.type
                gson.fromJson(albumsJson, type)
            } else {
                emptyList()
            }
        }

        override fun onTouchEvent(event: MotionEvent) {
            // Let GestureDetector handle double-tap detection
            gestureDetector.onTouchEvent(event)
            super.onTouchEvent(event)
        }
        
        private fun skipToNextWallpaper() {
            if (slideshowImages.isEmpty()) return
            
            // Cancel current alarm to reset timer
            pendingIntent?.let { alarmManager.cancel(it) }
            
            // Load and transition to next wallpaper
            val nextImageUri = getNextImage()
            sharedCurrentImageUri = nextImageUri // Update shared state
            val newDrawable = loadDrawableFromUri(nextImageUri)
            if (newDrawable != null) {
                startTransition(newDrawable, nextImageUri)
                
                // Save the last switch timestamp for double-tap skip
                settingsPrefs.edit()
                    .putLong("last_switch_time", System.currentTimeMillis())
                    .apply()
            }
            
            // Restart the timer from now (fresh countdown)
            scheduleNextUpdate()
        }

        override fun onCommand(action: String?, x: Int, y: Int, z: Int, extras: android.os.Bundle?, resultRequested: Boolean): android.os.Bundle? {
            Log.d("WallE", "onCommand: action=$action")
            
            // Detect when keyguard is going away (unlocking)
            if (action == "android.wallpaper.keyguardgoingaway") {
                isKeyguardGoingAway = true
                // Clear blur cache immediately
                cachedBlurredBitmap?.recycle()
                cachedBlurredBitmap = null
                Log.d("WallE", "Keyguard going away - clearing blur")
            }
            
            // Redraw when we get a command (might happen during AOD transitions)
            drawFrame()
            return super.onCommand(action, x, y, z, extras, resultRequested)
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            isVisible = visible
            Log.d("WallE", "onVisibilityChanged: visible=$visible, currentDrawable=${currentDrawable != null}")
            
            // Redraw immediately when visibility changes to apply blur if needed
            if (visible) {
                // If drawable is null, try to reload it from shared state or current URI
                if (currentDrawable == null) {
                    Log.w("WallE", "Drawable is null on visibility change, attempting to reload...")
                    AppLogger.w("Visibility changed but drawable is null - attempting recovery")
                    val currentUri = settingsPrefs.getString("current_wallpaper_uri", null)
                    if (currentUri != null) {
                        val reloadedDrawable = loadDrawableFromUri(currentUri)
                        if (reloadedDrawable != null) {
                            currentDrawable = reloadedDrawable
                            Log.d("WallE", "Successfully reloaded drawable from: $currentUri")
                            AppLogger.i("Successfully recovered drawable on visibility change")
                        } else {
                            Log.e("WallE", "Failed to reload drawable, trying to sync from shared state")
                            AppLogger.e("Failed to recover drawable - attempting sync")
                            syncFromSharedState()
                        }
                    } else if (sharedCurrentImageUri != null) {
                        Log.d("WallE", "No saved URI, syncing from shared state")
                        syncFromSharedState()
                    }
                }
                
                // Clear cached blur when becoming visible to ensure fresh state check
                cachedBlurredBitmap?.recycle()
                cachedBlurredBitmap = null
                drawFrame()
                // Multiple delayed redraws to catch keyguard state changes and surface readiness
                handler.postDelayed({ drawFrame() }, 100)
                handler.postDelayed({ drawFrame() }, 250)
                handler.postDelayed({ drawFrame() }, 500)
                handler.postDelayed({ drawFrame() }, 1000)
            } else {
                drawFrame()
            }
            // Note: We no longer pause/resume the handler here - it continues in the background
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            super.onSurfaceDestroyed(holder)
            
            // Mark surface as invalid first to prevent any new draws
            isSurfaceValid = false
            
            // Cancel all pending handler callbacks to prevent drawing on destroyed surface
            handler.removeCallbacksAndMessages(null)
            
            // Unregister screen state receiver (per-engine)
            try {
                unregisterReceiver(screenStateReceiver)
            } catch (e: Exception) {
                // Receiver might not be registered
            }
            
            // Unregister this engine first
            synchronized(engines) {
                engines.remove(this)
                
                // Only cancel alarm and unregister global receiver if this was the LAST engine
                if (engines.isEmpty()) {
                    pendingIntent?.let { alarmManager.cancel(it) }
                    pendingIntent = null
                    
                    // Unregister global receiver
                    synchronized(MyWallpaperService::class.java) {
                        if (isGlobalReceiverRegistered && globalReceiver != null) {
                            try {
                                applicationContext.unregisterReceiver(globalReceiver)
                                isGlobalReceiverRegistered = false
                                Log.d("WallE", "Global receiver unregistered")
                            } catch (e: Exception) {
                                Log.e("WallE", "Error unregistering global receiver", e)
                            }
                        }
                    }
                }
            }
            
            settingsPrefs.unregisterOnSharedPreferenceChangeListener(settingsPrefsListener)
            albumPrefs.unregisterOnSharedPreferenceChangeListener(albumPrefsListener)
        }
    }
}