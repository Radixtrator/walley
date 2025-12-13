package com.radixtrator.wall_e

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.animation.AccelerateDecelerateInterpolator
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.radixtrator.wall_e.data.Album
import java.io.IOException

class MyWallpaperService : WallpaperService() {

    companion object {
        // Shared state across all engines (for foldable devices with multiple screens)
        private var sharedCurrentImageUri: String? = null
        private var sharedPreviousImageUri: String? = null
        private var sharedIsAnimating = false
        private var sharedAnimationStartTime = 0L
        private val engines = mutableListOf<MyWallpaperEngine>()
        
        // Shared handler for timer - survives across engine creation/destruction
        private val sharedHandler = Handler(Looper.getMainLooper())
        
        // Shared runnable - only ONE instance for ALL engines
        // This ensures removeCallbacks() actually removes ALL scheduled updates
        private val sharedUpdateImageRunnable = Runnable {
            // Get the first available engine to execute the update
            synchronized(engines) {
                val activeEngine = engines.firstOrNull()
                activeEngine?.executeScheduledUpdate()
            }
        }
    }

    override fun onCreateEngine(): Engine {
        return MyWallpaperEngine()
    }

    private inner class MyWallpaperEngine : Engine() {

        private var currentDrawable: Drawable? = null
        private var previousDrawable: Drawable? = null
        private val handler = Handler(Looper.getMainLooper())
        private var slideshowImages = mutableListOf<String>()
        private var shuffledQueue = mutableListOf<String>() // For random order without repeats
        private var currentImageIndex = 0
        private var slideshowInterval = 30000L // Default 30 seconds
        private var randomOrder = false
        private var isVisible = true
        private var doubleTapEnabled = true
        private lateinit var settingsPrefs: SharedPreferences
        private lateinit var albumPrefs: SharedPreferences
        
        // Animation properties
        private var isAnimating = false
        private var animationAlpha = 0f
        private val animationDuration = 500L // 500ms for smooth, luxurious fade
        private val animationFrameDelay = 16L // 60fps - smooth and efficient
        private val animationInterpolator = AccelerateDecelerateInterpolator() // Easing for natural motion
        
        // Double tap detection
        private var lastTapTime = 0L
        private val doubleTapTimeout = 300L // 300ms window for double tap
        
        private val settingsPrefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                "interval_value", "interval_unit", "random_order", "double_tap_enabled" -> {
                    // Settings changed, reload and restart slideshow
                    sharedHandler.removeCallbacks(sharedUpdateImageRunnable)
                    loadSettings()
                    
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
                sharedHandler.removeCallbacks(sharedUpdateImageRunnable)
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
                    
                    currentDrawable = loadDrawableFromUri(getNextImage())
                    drawFrame()
                    scheduleNextUpdate()
                }
            }
        }

        // Called by the shared timer runnable
        fun executeScheduledUpdate() {
            if (slideshowImages.isNotEmpty()) {
                // Load the new wallpaper and start transition animation
                val nextImageUri = getNextImage()
                sharedCurrentImageUri = nextImageUri // Update shared state
                val newDrawable = loadDrawableFromUri(nextImageUri)
                if (newDrawable != null) {
                    startTransition(newDrawable)
                }
                
                // Restart the timer after wallpaper change animation is complete
                scheduleNextUpdate()
            }
        }
        
        private fun scheduleNextUpdate() {
            // ALWAYS remove any existing callbacks first - this is the critical part
            // Use sharedHandler and sharedUpdateImageRunnable so there's only ONE timer
            sharedHandler.removeCallbacks(sharedUpdateImageRunnable)
            
            // Always schedule a fresh timer if we have images
            if (slideshowImages.isNotEmpty()) {
                sharedHandler.postDelayed(sharedUpdateImageRunnable, slideshowInterval)
            }
        }
        
        private val animationRunnable = object : Runnable {
            override fun run() {
                if (!isAnimating) return
                
                val elapsed = System.currentTimeMillis() - animationStartTime
                val linearProgress = (elapsed.toFloat() / animationDuration).coerceIn(0f, 1f)
                
                // Apply interpolator for smooth easing (slow-in, fast-middle, slow-out)
                animationAlpha = animationInterpolator.getInterpolation(linearProgress)
                
                if (isVisible) {
                    drawFrame()
                }
                
                if (linearProgress >= 1f) {
                    // Animation complete
                    isAnimating = false
                    previousDrawable = null
                    animationAlpha = 1f
                } else {
                    // Continue animation
                    handler.postDelayed(this, animationFrameDelay)
                }
            }
        }
        
        private var animationStartTime = 0L
        
        private fun startTransition(newDrawable: Drawable) {
            // Store the current drawable as previous for fade-out
            previousDrawable = currentDrawable
            currentDrawable = newDrawable
            
            // Start the fade animation
            isAnimating = true
            animationAlpha = 0f
            animationStartTime = System.currentTimeMillis()
            handler.post(animationRunnable)
            
            // Sync with all other engines (for multi-screen support)
            syncTransitionToOtherEngines()
        }
        
        private fun syncTransitionToOtherEngines() {
            // Only sync if there are multiple screens (foldable device)
            if (engines.size <= 1) return
            
            synchronized(engines) {
                // Update shared state
                sharedPreviousImageUri = sharedCurrentImageUri
                sharedCurrentImageUri = if (currentDrawable is BitmapDrawable) {
                    // We need to track the URI, not the drawable
                    // The URI is already tracked in the updateImageRunnable and skipToNextWallpaper
                    sharedCurrentImageUri
                } else {
                    sharedCurrentImageUri
                }
                sharedIsAnimating = isAnimating
                sharedAnimationStartTime = animationStartTime
                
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
                previousDrawable = currentDrawable
                currentDrawable = loadDrawableFromUri(sharedCurrentImageUri!!)
                
                if (sharedIsAnimating) {
                    isAnimating = true
                    animationStartTime = sharedAnimationStartTime
                    // Calculate current alpha based on shared animation start time
                    val elapsed = System.currentTimeMillis() - animationStartTime
                    val linearProgress = (elapsed.toFloat() / animationDuration).coerceIn(0f, 1f)
                    animationAlpha = animationInterpolator.getInterpolation(linearProgress)
                    
                    if (linearProgress < 1f) {
                        handler.post(animationRunnable)
                    }
                }
                
                if (isVisible) {
                    drawFrame()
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
            
            // Register this engine for multi-screen sync
            synchronized(engines) {
                engines.add(this)
            }
            
            settingsPrefs = getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
            albumPrefs = getSharedPreferences("album_prefs", Context.MODE_PRIVATE)
            
            settingsPrefs.registerOnSharedPreferenceChangeListener(settingsPrefsListener)
            albumPrefs.registerOnSharedPreferenceChangeListener(albumPrefsListener)
            
            loadSettings()
            loadSlideshowImages()
            
            // Check if there's already a shared state (another screen is active)
            if (sharedCurrentImageUri != null && slideshowImages.isNotEmpty()) {
                // Sync with existing wallpaper on other screen
                currentDrawable = loadDrawableFromUri(sharedCurrentImageUri!!)
                if (sharedIsAnimating && sharedPreviousImageUri != null) {
                    previousDrawable = loadDrawableFromUri(sharedPreviousImageUri!!)
                    isAnimating = true
                    animationStartTime = sharedAnimationStartTime
                    handler.post(animationRunnable)
                }
                drawFrame()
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
                currentDrawable = loadDrawableFromUri(nextImageUri)
                drawFrame()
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
                val inputStream = contentResolver.openInputStream(uri)
                val bitmap = BitmapFactory.decodeStream(inputStream)
                inputStream?.close()
                BitmapDrawable(resources, bitmap)
            } catch (e: IOException) {
                e.printStackTrace()
                null
            }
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
                // Image is taller than canvas - fit width and center vertically
                val scaledHeight = (canvasWidth / imageRatio).toInt()
                val offsetY = (canvasHeight - scaledHeight) / 2
                bounds = Rect(0, offsetY, canvasWidth, offsetY + scaledHeight)
            }
            
            return bounds
        }

        private fun drawFrame() {
            val holder = surfaceHolder
            var canvas: Canvas? = null
            try {
                canvas = holder.lockCanvas()
                if (canvas != null) {
                    if (isAnimating && previousDrawable != null && currentDrawable != null) {
                        // Draw cross-fade animation with center-crop
                        val prevBounds = calculateCenterCropBounds(previousDrawable!!, canvas.width, canvas.height)
                        val currBounds = calculateCenterCropBounds(currentDrawable!!, canvas.width, canvas.height)
                        
                        previousDrawable?.bounds = prevBounds
                        currentDrawable?.bounds = currBounds
                        
                        // Draw previous image (fading out)
                        previousDrawable?.alpha = ((1f - animationAlpha) * 255).toInt()
                        previousDrawable?.draw(canvas)
                        
                        // Draw current image (fading in)
                        currentDrawable?.alpha = (animationAlpha * 255).toInt()
                        currentDrawable?.draw(canvas)
                    } else if (currentDrawable != null) {
                        // Draw current image at full opacity with center-crop
                        val bounds = calculateCenterCropBounds(currentDrawable!!, canvas.width, canvas.height)
                        currentDrawable?.bounds = bounds
                        currentDrawable?.alpha = 255
                        currentDrawable?.draw(canvas)
                    }
                }
            } finally {
                if (canvas != null) {
                    holder.unlockCanvasAndPost(canvas)
                }
            }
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
            // Check if double tap is enabled
            if (!doubleTapEnabled) {
                super.onTouchEvent(event)
                return
            }
            
            if (event.action == MotionEvent.ACTION_DOWN) {
                val currentTime = System.currentTimeMillis()
                if (currentTime - lastTapTime < doubleTapTimeout) {
                    // Double tap detected - skip to next wallpaper
                    skipToNextWallpaper()
                    lastTapTime = 0L // Reset to prevent triple tap
                } else {
                    lastTapTime = currentTime
                }
            }
            super.onTouchEvent(event)
        }
        
        private fun skipToNextWallpaper() {
            if (slideshowImages.isEmpty()) return
            
            // Cancel current timer and any ongoing animation to fully reset
            sharedHandler.removeCallbacks(sharedUpdateImageRunnable)
            handler.removeCallbacks(animationRunnable)
            
            // Load and transition to next wallpaper
            val nextImageUri = getNextImage()
            sharedCurrentImageUri = nextImageUri // Update shared state
            val newDrawable = loadDrawableFromUri(nextImageUri)
            if (newDrawable != null) {
                startTransition(newDrawable)
            }
            
            // Restart the timer from now (fresh countdown)
            scheduleNextUpdate()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            isVisible = visible
            // Redraw immediately when becoming visible to show the current image
            if (visible) {
                drawFrame()
            }
            // Note: We no longer pause/resume the handler here - it continues in the background
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            super.onSurfaceDestroyed(holder)
            
            // Unregister this engine first
            synchronized(engines) {
                engines.remove(this)
                
                // Only remove callbacks if this was the LAST engine
                // If there are other engines still active, they should keep the timer running
                if (engines.isEmpty()) {
                    sharedHandler.removeCallbacks(sharedUpdateImageRunnable)
                    handler.removeCallbacks(animationRunnable)
                }
            }
            
            settingsPrefs.unregisterOnSharedPreferenceChangeListener(settingsPrefsListener)
            albumPrefs.unregisterOnSharedPreferenceChangeListener(albumPrefsListener)
        }
    }
}