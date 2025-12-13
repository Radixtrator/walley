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
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.radixtrator.wall_e.data.Album
import java.io.IOException

class MyWallpaperService : WallpaperService() {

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
        private lateinit var settingsPrefs: SharedPreferences
        private lateinit var albumPrefs: SharedPreferences
        
        // Animation properties
        private var isAnimating = false
        private var animationAlpha = 0f
        private val animationDuration = 300L // 300ms fade duration for quick, smooth transition
        private val animationFrameDelay = 8L // ~120fps for ultra-smooth animation
        
        // Double tap detection
        private var lastTapTime = 0L
        private val doubleTapTimeout = 300L // 300ms window for double tap
        
        private val settingsPrefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                "interval_value", "interval_unit", "random_order" -> {
                    // Settings changed, reload and restart slideshow
                    handler.removeCallbacks(updateImageRunnable)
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
                    
                    handler.postDelayed(updateImageRunnable, slideshowInterval)
                }
            }
        }
        
        private val albumPrefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "albums") {
                // Albums changed (added, deleted, or slideshow toggled), reload images
                handler.removeCallbacks(updateImageRunnable)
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
                    handler.postDelayed(updateImageRunnable, slideshowInterval)
                }
            }
        }

        private val updateImageRunnable = object : Runnable {
            override fun run() {
                if (slideshowImages.isNotEmpty()) {
                    // Buffer the timer: pause until wallpaper change is complete
                    handler.removeCallbacks(this)
                    
                    // Load the new wallpaper and start transition animation
                    val newDrawable = loadDrawableFromUri(getNextImage())
                    if (newDrawable != null) {
                        startTransition(newDrawable)
                    }
                    
                    // Restart the timer after wallpaper change animation is complete
                    // Add animation duration to account for the transition
                    handler.postDelayed(this, slideshowInterval)
                }
            }
        }
        
        private val animationRunnable = object : Runnable {
            override fun run() {
                if (!isAnimating) return
                
                val elapsed = System.currentTimeMillis() - animationStartTime
                animationAlpha = (elapsed.toFloat() / animationDuration).coerceIn(0f, 1f)
                
                if (isVisible) {
                    drawFrame()
                }
                
                if (animationAlpha >= 1f) {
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
            settingsPrefs = getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
            albumPrefs = getSharedPreferences("album_prefs", Context.MODE_PRIVATE)
            
            settingsPrefs.registerOnSharedPreferenceChangeListener(settingsPrefsListener)
            albumPrefs.registerOnSharedPreferenceChangeListener(albumPrefsListener)
            
            loadSettings()
            loadSlideshowImages()
            if (slideshowImages.isNotEmpty()) {
                currentImageIndex = 0
                // Initialize shuffled queue for random mode
                if (randomOrder) {
                    shuffledQueue.clear()
                    shuffledQueue.addAll(slideshowImages)
                    shuffledQueue.shuffle()
                }
                currentDrawable = loadDrawableFromUri(getNextImage())
                drawFrame()
                // Start the slideshow
                handler.postDelayed(updateImageRunnable, slideshowInterval)
            }
        }

        private fun loadSettings() {
            val sharedPreferences = getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
            val intervalValue = sharedPreferences.getInt("interval_value", 5)
            val intervalUnit = sharedPreferences.getInt("interval_unit", 1) // 0=seconds, 1=minutes, 2=hours
            randomOrder = sharedPreferences.getBoolean("random_order", false)
            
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
            
            // Shuffle only if NOT using random order (to avoid double randomness)
            if (!randomOrder && slideshowImages.isNotEmpty()) {
                slideshowImages.shuffle()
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
            return super.onTouchEvent(event)
        }
        
        private fun skipToNextWallpaper() {
            if (slideshowImages.isEmpty()) return
            
            // Cancel current timer and animation
            handler.removeCallbacks(updateImageRunnable)
            
            // Load and transition to next wallpaper
            val newDrawable = loadDrawableFromUri(getNextImage())
            if (newDrawable != null) {
                startTransition(newDrawable)
            }
            
            // Restart the timer from now
            handler.postDelayed(updateImageRunnable, slideshowInterval)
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
            handler.removeCallbacks(updateImageRunnable)
            handler.removeCallbacks(animationRunnable)
            settingsPrefs.unregisterOnSharedPreferenceChangeListener(settingsPrefsListener)
            albumPrefs.unregisterOnSharedPreferenceChangeListener(albumPrefsListener)
        }
    }
}