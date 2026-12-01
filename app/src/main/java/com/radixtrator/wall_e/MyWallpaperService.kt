package com.radixtrator.wall_e

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.Display
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.SurfaceHolder
import androidx.core.content.ContextCompat
import com.radixtrator.wall_e.data.Album
import com.radixtrator.wall_e.data.ScreenKind
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MyWallpaperService : WallpaperService() {

    companion object {
        const val ACTION_UPDATE_WALLPAPER = "com.radixtrator.wall_e.UPDATE_WALLPAPER"
        const val ACTION_ALBUMS_CHANGED = "com.radixtrator.wall_e.ALBUMS_CHANGED"
        
        // The image currently shown, per kind of screen. A foldable's cover and main screens can
        // show different albums, so each screen kind tracks its own; engines on the same kind of
        // screen mirror each other.
        private val sharedCurrentImageUris = mutableMapOf<ScreenKind, String>()
        private val engines = mutableListOf<MyWallpaperEngine>()
        
        // Keep handler for UI updates and short delays, but use Foreground Service for main timer
        private val sharedHandler = Handler(Looper.getMainLooper())

        /**
         * Serialises off-main-thread image decoding for every engine.
         *
         * Single-threaded on purpose: decodes are memory-hungry, and running two at once on a
         * foldable's pair of engines is a good way to meet the heap ceiling.
         */
        private val decodeExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "walley-decode").apply { priority = Thread.MIN_PRIORITY }
        }
        
        /** How often, and for how long after waking, to check for an unlock (see unlockWatcher). */
        private const val UNLOCK_POLL_MS = 200L
        private const val UNLOCK_WATCH_MS = 30_000L

        // Global broadcast receiver to handle timer triggers even when engines are sleeping
        private var globalReceiver: BroadcastReceiver? = null
        private var isGlobalReceiverRegistered = false
        
        /**
         * True when at least one engine is drawing to a screen right now.
         *
         * [WallpaperScheduler] uses this to decide whether a wakeup is worth scheduling at all.
         */
        fun hasEngineOnScreen(): Boolean = synchronized(engines) { engines.any { it.isOnScreen() } }

        /**
         * The engine a timer tick should drive.
         *
         * Preview engines and engines whose surface has gone away still sit in [engines] for a
         * while, and driving one of those means the tick is silently lost — the visible engine
         * keeps showing whatever it had. Prefer an engine that is actually on screen.
         *
         * Callers must already hold the [engines] lock.
         */
        private fun primaryEngine(): MyWallpaperEngine? =
            engines.firstOrNull { it.isOnScreen() }
                ?: engines.lastOrNull { it.hasLiveSurface() }
                ?: engines.lastOrNull()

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

    /**
     * Gives the pre-decoded images back when the system is short on memory.
     *
     * A preload is a whole screen-sized bitmap per engine, held purely to make the next switch
     * instant. That is a luxury, and the first thing worth surrendering under pressure.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level < TRIM_MEMORY_RUNNING_LOW) return
        synchronized(engines) {
            engines.forEach { it.discardPreload() }
        }
        Log.d("WallE", "onTrimMemory($level): released preloaded images")
    }

    private inner class MyWallpaperEngine : Engine() {

        private var currentDrawable: Drawable? = null
        private var cachedBlurredBitmap: Bitmap? = null
        private val handler = Handler(Looper.getMainLooper())
        private var slideshowImages = mutableListOf<String>()

        /** Which kind of screen this engine draws on; decides which albums it shows. */
        var screenKind = ScreenKind.MAIN
            private set

        /** The image shown on screens of this engine's kind (see [sharedCurrentImageUris]). */
        private var sharedCurrentImageUri: String?
            get() = synchronized(sharedCurrentImageUris) { sharedCurrentImageUris[screenKind] }
            set(value) = synchronized(sharedCurrentImageUris) {
                if (value == null) sharedCurrentImageUris.remove(screenKind)
                else sharedCurrentImageUris[screenKind] = value
            }

        private fun detectScreenKind(): ScreenKind {
            val (displayId, metrics) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val ctx = displayContext
                (ctx?.display?.displayId ?: Display.DEFAULT_DISPLAY) to
                    (ctx?.resources?.displayMetrics ?: resources.displayMetrics)
            } else {
                Display.DEFAULT_DISPLAY to resources.displayMetrics
            }
            return ScreenDetector.classify(
                this@MyWallpaperService, displayId,
                metrics.widthPixels, metrics.heightPixels, metrics.density
            )
        }

        /** Re-checks the screen (e.g. after a fold) and swaps albums if it changed. */
        private fun refreshScreenKind() {
            val kind = detectScreenKind()
            if (kind != screenKind) {
                Log.d("WallE", "Engine moved from $screenKind to $kind screen")
                screenKind = kind
                reloadAlbums()
            }
        }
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
        private var isKeyguardGoingAway = false // Track when unlocking

        /** Whether the frame on screen right now is the blurred lock-screen version. */
        private var lastFrameBlurred = false

        /**
         * Unblurs as soon as the phone is unlocked.
         *
         * The unlock used to be detected only through ACTION_USER_PRESENT and the
         * "keyguardgoingaway" wallpaper command. Neither is guaranteed to reach a wallpaper's
         * process (some Android versions and OEM builds never deliver either), and then the home
         * screen stayed blurred until the next image change. So while a blurred frame is on
         * screen after waking, poll the lock state briefly and redraw the moment it clears.
         */
        private var unlockChecksLeft = 0
        private val unlockWatcher = object : Runnable {
            override fun run() {
                if (!isVisible || !lastFrameBlurred || !blurLockscreen) return
                val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                val power = getSystemService(Context.POWER_SERVICE) as? PowerManager
                val unlocked = keyguard?.isKeyguardLocked == false && power?.isInteractive != false
                if (unlocked) {
                    Log.d("WallE", "Unlock detected by polling - redrawing sharp")
                    isKeyguardGoingAway = true
                    drawFrame()
                    return
                }
                if (--unlockChecksLeft > 0) handler.postDelayed(this, UNLOCK_POLL_MS)
            }
        }

        private fun watchForUnlock() {
            handler.removeCallbacks(unlockWatcher)
            if (!blurLockscreen) return
            unlockChecksLeft = (UNLOCK_WATCH_MS / UNLOCK_POLL_MS).toInt()
            handler.postDelayed(unlockWatcher, UNLOCK_POLL_MS)
        }
        private var drawRetryCount = 0 // Track canvas lock retry attempts
        private val maxDrawRetries = 5 // Maximum retry attempts for canvas lock
        private var isSurfaceValid = false // Track if surface is still valid

        // The next image, decoded ahead of time so switching it in costs nothing. See
        // preloadNextImage for why this exists.
        private var preloadedUri: String? = null
        private var preloadedDrawable: Drawable? = null
        private var preloadInFlight = false

        /**
         * Bumped on every queue reset, so a decode that was already running when the queue
         * changed can be told apart from one that still belongs to it.
         */
        private var queueGeneration = 0

        /** Whether this engine can still draw — see [primaryEngine]. */
        fun hasLiveSurface(): Boolean = isSurfaceValid

        /** Whether this engine is the one the user is currently looking at. */
        fun isOnScreen(): Boolean = isVisible && isSurfaceValid


        // Timestamp of the last successful advance. Both the in-engine ticker and the alarm
        // can fire for the same slot; this makes a duplicate tick a no-op instead of skipping
        // an image.
        private var lastAdvanceAtMs = 0L

        // Recovery backoff to prevent tight recovery loops when no valid images exist
        private var lastRecoveryAttemptTime = 0L
        private var recoveryFailCount = 0
        private val maxRecoveryFailsBeforeCooldown = 3
        private val recoveryCooldownMs = 10_000L // 10 seconds between recovery bursts
        
        // Double tap detection using GestureDetector (lazy to ensure context is available)
        private val gestureDetector by lazy {
            GestureDetector(this@MyWallpaperService, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    if (doubleTapEnabled) {
                        // Only allow double-tap skip on the homescreen, not the lockscreen
                        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                        if (km?.isKeyguardLocked == true) {
                            Log.d("WallE", "Double-tap ignored: device is locked")
                            return false
                        }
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
                        
                        // If drawable is null, try to recover it (respecting cooldown)
                        if (currentDrawable == null) {
                            val now = System.currentTimeMillis()
                            if (recoveryFailCount < maxRecoveryFailsBeforeCooldown ||
                                (now - lastRecoveryAttemptTime) >= recoveryCooldownMs) {
                                Log.w("WallE", "Drawable is null on SCREEN_OFF, attempting to reload...")
                                val currentUri = settingsPrefs.getString("current_wallpaper_uri", null)
                                if (currentUri != null) {
                                    currentDrawable = loadDrawableFromUri(currentUri)
                                    if (currentDrawable != null) recoveryFailCount = 0
                                } else if (sharedCurrentImageUri != null) {
                                    syncFromSharedState()
                                }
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
                        
                        // If drawable is null, try to recover it (respecting cooldown)
                        if (currentDrawable == null) {
                            val now = System.currentTimeMillis()
                            if (recoveryFailCount < maxRecoveryFailsBeforeCooldown ||
                                (now - lastRecoveryAttemptTime) >= recoveryCooldownMs) {
                                Log.w("WallE", "Drawable is null on SCREEN_ON, attempting to reload...")
                                val currentUri = settingsPrefs.getString("current_wallpaper_uri", null)
                                if (currentUri != null) {
                                    currentDrawable = loadDrawableFromUri(currentUri)
                                    if (currentDrawable != null) recoveryFailCount = 0
                                } else if (sharedCurrentImageUri != null) {
                                    syncFromSharedState()
                                }
                            }
                        }
                        
                        cachedBlurredBitmap?.recycle()
                        cachedBlurredBitmap = null
                        drawFrame()
                        handler.postDelayed({ drawFrame() }, 100)
                        handler.postDelayed({ drawFrame() }, 300)
                        handler.postDelayed({ drawFrame() }, 500)
                        watchForUnlock()
                    }
                    Intent.ACTION_USER_PRESENT -> {
                        // User unlocked - ensure isKeyguardGoingAway is set even if onCommand didn't fire
                        isKeyguardGoingAway = true
                        Log.d("WallE", "Screen state changed: ${intent.action} (user unlocked), isKeyguardGoingAway=true, currentDrawable=${currentDrawable != null}")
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
                "interval_value", "interval_unit" -> {
                    // Timer interval changed - restart the timer with new interval
                    AppLogger.i("Settings: interval changed, restarting timer")
                    loadSettings() // before restart(), so the new interval is what gets armed
                    WallpaperScheduler.restart(applicationContext)
                    startVisibleTicker()
                }
                "random_order" -> {
                    loadSettings()
                    // Reset shuffled queue when random order changes
                    resetQueue()
                }
                "double_tap_enabled" -> {
                    loadSettings()
                }
                "blur_lockscreen", "blur_strength" -> {
                    loadSettings()
                    // Clear cached blur if strength changed
                    cachedBlurredBitmap?.recycle()
                    cachedBlurredBitmap = null
                    drawFrame()
                }
            }
        }
        
        private val albumPrefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "albums") {
                // Albums changed (added, deleted, or slideshow toggled), reload images
                reloadAlbums()
            }
        }

        /**
         * Ticks the slideshow while the wallpaper is actually on screen.
         *
         * The alarm scheduler is coarse by design (inexact alarms, 1-minute floor), so intervals
         * shorter than that are honoured here instead — which is exactly when the user is looking
         * at the wallpaper and can tell.
         */
        private val visibleTickRunnable = object : Runnable {
            override fun run() {
                if (!isVisible) return
                executeScheduledUpdate()
                // With nothing to show there is no countdown to keep; scheduleNextUpdate restarts
                // the ticker once images come back.
                if (slideshowImages.isEmpty()) return
                // Re-read the shared deadline rather than assuming a whole interval: the alarm
                // may have advanced the slideshow while we were off screen.
                handler.postDelayed(
                    this,
                    WallpaperScheduler.remainingMs(applicationContext).coerceAtLeast(1_000L)
                )
            }
        }

        /**
         * (Re)posts the on-screen tick for whatever is left of the shared countdown.
         *
         * Posting a whole interval here is what used to stall the slideshow: this runs on every
         * visibility change, so on a phone that is picked up and put down the countdown restarted
         * long before it could elapse.
         */
        private fun startVisibleTicker() {
            handler.removeCallbacks(visibleTickRunnable)
            if (isVisible && slideshowImages.isNotEmpty()) {
                handler.postDelayed(
                    visibleTickRunnable,
                    WallpaperScheduler.remainingMs(applicationContext)
                )
            }
        }

        private fun stopVisibleTicker() {
            handler.removeCallbacks(visibleTickRunnable)
        }

        // Called by the shared timer runnable
        fun executeScheduledUpdate() {
            Log.d("WallE", "executeScheduledUpdate called - images count: ${slideshowImages.size}")

            // Ignore a second tick for the same slot. Both timing sources now aim at the same
            // deadline, so a duplicate lands within seconds — capping the window keeps a long
            // interval from swallowing an alarm that genuinely ran late.
            val now = System.currentTimeMillis()
            val duplicateWindowMs = (slideshowInterval / 4).coerceAtMost(10_000L)
            if (lastAdvanceAtMs != 0L && now - lastAdvanceAtMs < duplicateWindowMs) {
                Log.d("WallE", "executeScheduledUpdate: ignoring duplicate tick")
                return
            }
            lastAdvanceAtMs = now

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

                // Usually already decoded and waiting, which is the whole point: no disk read on
                // the main thread at the moment the wallpaper appears.
                takePreloaded()?.let { (uri, drawable) ->
                    nextImageUri = uri
                    newDrawable = drawable
                }

                while (attempts < maxAttempts && newDrawable == null) {
                    nextImageUri = getNextImage()
                    Log.d("WallE", "Attempting to load image (attempt ${attempts + 1}/$maxAttempts): $nextImageUri")
                    newDrawable = loadDrawableFromUri(nextImageUri)
                    
                    if (newDrawable == null) {
                        Log.e("WallE", "Failed to load drawable for: $nextImageUri, trying next image...")
                        attempts++
                    }
                }
                
                // If first 3 attempts failed, try all remaining images
                if (newDrawable == null && slideshowImages.size > maxAttempts) {
                    Log.w("WallE", "First $maxAttempts failed, scanning all ${slideshowImages.size} images")
                    for (uri in slideshowImages) {
                        val candidate = loadDrawableFromUri(uri)
                        if (candidate != null) {
                            newDrawable = candidate
                            nextImageUri = uri
                            break
                        }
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

                    // Roll the shared deadline forward now that this slot is spent, so every
                    // timing source lines up on the same next due time.
                    WallpaperScheduler.scheduleNext(applicationContext)

                    // Get the following image ready while nothing is waiting on it.
                    preloadNextImage()
                } else {
                    Log.e("WallE", "Failed to load any drawable after $maxAttempts attempts, keeping current wallpaper")
                    AppLogger.w("Failed to load new wallpaper after $maxAttempts attempts")
                }
                
                // No need to call scheduleNextUpdate() here — the timer service's
                // scheduleAtFixedRate already handles repeating ticks. Calling start()
                // again would cancel the running timer and reset it unnecessarily.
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
         * Advances immediately if the wallpaper is overdue, called as it comes back on screen.
         *
         * This is what lets the scheduler stay silent while the screen is off. It deliberately
         * advances by one image however long we were away: the user only ever sees one, and
         * burning a slot per elapsed interval would tear through the shuffle deck for nothing.
         *
         * The decision is made on `last_switch_time` rather than the deadline, because the alarm
         * receiver rolls the deadline forward whether or not an engine was around to act on it.
         */
        private fun catchUpIfOverdue() {
            if (slideshowImages.isEmpty()) return

            val lastSwitchAt = settingsPrefs.getLong("last_switch_time", 0L)
            if (lastSwitchAt == 0L) return // never switched, so nothing is owed

            val overdueBy = System.currentTimeMillis() - lastSwitchAt
            if (overdueBy < slideshowInterval) return

            AppLogger.i("Wallpaper overdue by ${overdueBy / 1000}s on becoming visible, catching up")
            executeScheduledUpdate()
        }

        /**
         * Re-reads the active albums and, if the image set actually changed, restarts the
         * slideshow from the top of the new set.
         *
         * Both entry points land here — the album-prefs listener for hand toggles, and
         * ACTION_ALBUMS_CHANGED for time and location rules — and a rule fires both of them for
         * the same write. Comparing against the set already loaded makes the second delivery a
         * no-op instead of a second transition racing the first.
         */
        fun reloadAlbums() {
            val previousImages = slideshowImages.toList()
            loadSlideshowImages()

            // Reset recovery cooldown since album data changed
            recoveryFailCount = 0

            if (slideshowImages == previousImages) {
                AppLogger.d("Albums changed but the slideshow set is unchanged, keeping queue")
                if (slideshowImages.isNotEmpty()) scheduleNextUpdate()
                return
            }

            if (slideshowImages.isEmpty()) {
                // No images - stop the timer
                stopVisibleTicker()
                WallpaperScheduler.stop(applicationContext)
                AppLogger.w("No images after album reload - timer stopped")
                return
            }

            AppLogger.i("Albums reloaded: ${slideshowImages.size} images in new slideshow")
            resetQueue()

            // Load and display the first image from the new album set
            val firstImageUri = getNextImage()
            val newDrawable = loadDrawableFromUri(firstImageUri)

            if (newDrawable != null) {
                sharedCurrentImageUri = firstImageUri
                // startTransition persists current_wallpaper_uri, so a later recovery cannot
                // resurrect an image from the album set we just left.
                startTransition(newDrawable, firstImageUri)
                AppLogger.i("Switched to new album set")
            } else {
                AppLogger.e("Failed to load first image of the new album set")
            }

            // The new set deserves a full interval on screen, so reset rather than resume.
            WallpaperScheduler.restart(applicationContext)
            startVisibleTicker()
            preloadNextImage()
        }
        
        private fun scheduleNextUpdate() {
            // Every engine may call this; the alarm is keyed on a single PendingIntent, so
            // repeat calls replace rather than stack.

            Log.d("WallE", "scheduleNextUpdate: slideshowImages.size=${slideshowImages.size}, interval=${slideshowInterval}ms (${slideshowInterval/1000/60} min)")
            AppLogger.d("scheduleNextUpdate: images=${slideshowImages.size}, interval=${slideshowInterval/1000/60}min")
            
            try {
                if (slideshowImages.isNotEmpty()) {
                    WallpaperScheduler.start(applicationContext)
                    startVisibleTicker()
                } else {
                    stopVisibleTicker()
                    Log.w("WallE", "scheduleNextUpdate: No images in slideshow, timer NOT scheduled")
                    AppLogger.w("scheduleNextUpdate: No images, stopping timer")
                    WallpaperScheduler.stop(applicationContext)
                }
            } catch (e: Exception) {
                Log.e("WallE", "Error in scheduleNextUpdate", e)
                AppLogger.e("scheduleNextUpdate ERROR: ${e.message}")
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
                // Mirror onto other engines on the same kind of screen; a cover screen with its
                // own albums keeps its own image.
                engines.forEach { engine ->
                    if (engine != this && engine.screenKind == screenKind) {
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
        
        /**
         * Puts the queue back to the top of [slideshowImages].
         *
         * Call this whenever the image set itself changes, so the first image the user sees
         * afterwards actually comes from the new set.
         */
        private fun resetQueue() {
            // Anything already decoded came from the queue we are about to throw away, and
            // anything still decoding must not install itself once it finishes.
            discardPreload()
            queueGeneration++
            currentImageIndex = 0
            shuffledQueue.clear()
            if (randomOrder) {
                shuffledQueue.addAll(slideshowImages)
                shuffledQueue.shuffle()
            }
        }

        /**
         * Decodes the image due next, so that showing it costs a pointer swap and not a disk read.
         *
         * Decoding is only expensive at the moment it happens to be needed: the wallpaper coming
         * back on screen. Doing it there put a full read-and-decode on the main thread at unlock,
         * which read as the previous image sitting on screen for a beat before it changed. So we
         * pay the cost while nobody is waiting, on a background thread, instead.
         *
         * Note this consumes the next slot from the queue — [takePreloaded] hands it back.
         */
        private fun preloadNextImage() {
            // With a single image there is nothing to move on to, so a preload would just be a
            // second copy of what is already on screen.
            if (slideshowImages.size < 2) return
            if (preloadInFlight || preloadedDrawable != null) return

            val uri = getNextImage()
            val (targetWidth, targetHeight) = currentTargetSize()
            val generation = queueGeneration
            preloadInFlight = true

            decodeExecutor.execute {
                val drawable = loadDrawableFromUri(uri, targetWidth, targetHeight)
                handler.post {
                    preloadInFlight = false
                    // If the queue was reset while we were decoding, this image is no longer the
                    // one due next — keeping it could repeat a picture the shuffle deck has
                    // already dealt, or show one from an album that is no longer active.
                    if (drawable == null || generation != queueGeneration) {
                        (drawable as? BitmapDrawable)?.bitmap?.recycle()
                        return@post
                    }
                    preloadedUri = uri
                    preloadedDrawable = drawable
                    Log.d("WallE", "Preloaded next image: $uri")
                }
            }
        }

        /** The pre-decoded next image, or null if none is ready. Clears the slot. */
        private fun takePreloaded(): Pair<String, Drawable>? {
            val drawable = preloadedDrawable ?: return null
            val uri = preloadedUri ?: return null
            preloadedDrawable = null
            preloadedUri = null
            return uri to drawable
        }

        /** Drops an unused preload — on a queue reset, or when the system asks for memory back. */
        fun discardPreload() {
            (preloadedDrawable as? BitmapDrawable)?.bitmap?.recycle()
            preloadedDrawable = null
            preloadedUri = null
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
                // Sequential order: serve the current slot, then step on. Advancing first would
                // skip index 0, so a reset queue would never show its own first image.
                if (currentImageIndex !in slideshowImages.indices) currentImageIndex = 0
                val uri = slideshowImages[currentImageIndex]
                currentImageIndex = (currentImageIndex + 1) % slideshowImages.size
                return uri
            }
        }

        override fun onSurfaceChanged(
            holder: SurfaceHolder,
            format: Int,
            width: Int,
            height: Int
        ) {
            super.onSurfaceChanged(holder, format, width, height)
            Log.d("WallE", "onSurfaceChanged: ${width}x${height}")
            // Clear cached blur since dimensions changed (e.g. rotation)
            cachedBlurredBitmap?.recycle()
            cachedBlurredBitmap = null
            // Folding or unfolding can move this engine between the cover and main screens.
            refreshScreenKind()
            drawFrame()
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            
            // Mark surface as valid
            isSurfaceValid = true
            
            // Initialize app logger
            AppLogger.init(this@MyWallpaperService)
            AppLogger.i("WallpaperEngine surface created")
            
            // Register this engine for multi-screen sync. A surface can be destroyed and
            // recreated for the same engine (rotation, fold), so guard against listing it twice —
            // a duplicate outlives its removal and then shadows the live engine.
            synchronized(engines) {
                if (!engines.any { it === this }) engines.add(this)
            }
            
            // Register global receiver only once (shared across all engines)
            synchronized(MyWallpaperService::class.java) {
                if (globalReceiver == null) {
                    globalReceiver = object : BroadcastReceiver() {
                        override fun onReceive(context: Context?, intent: Intent?) {
                            when (intent?.action) {
                                ACTION_UPDATE_WALLPAPER -> {
                                    Log.d("WallE", "Global receiver: timer triggered wallpaper update")
                                    // One engine advances the queue; syncTransitionToOtherEngines
                                    // mirrors the result onto any other screen. With nothing on
                                    // screen we skip the decode entirely — catchUpIfOverdue picks
                                    // it up when the wallpaper reappears.
                                    synchronized(engines) {
                                        val target = primaryEngine()
                                        if (target != null && target.isOnScreen()) {
                                            target.executeScheduledUpdate()
                                        } else {
                                            Log.d("WallE", "Nothing on screen, deferring to catch-up")
                                        }
                                    }
                                }
                                ACTION_ALBUMS_CHANGED -> {
                                    Log.d("WallE", "Global receiver: Albums changed (rule triggered)")
                                    // Every engine keeps its own image list, and reloadAlbums is
                                    // a no-op when the set is unchanged, so tell them all.
                                    synchronized(engines) {
                                        engines.filter { it.hasLiveSurface() }
                                            .forEach { it.reloadAlbums() }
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
                    // ContextCompat handles the flag-taking overload only existing from API 26,
                    // and the flag itself only being honoured from API 33.
                    ContextCompat.registerReceiver(
                        applicationContext,
                        globalReceiver,
                        updateFilter,
                        ContextCompat.RECEIVER_NOT_EXPORTED
                    )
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
            ContextCompat.registerReceiver(
                this@MyWallpaperService,
                screenStateReceiver,
                screenFilter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            
            settingsPrefs = getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
            albumPrefs = getSharedPreferences("album_prefs", Context.MODE_PRIVATE)
            
            settingsPrefs.registerOnSharedPreferenceChangeListener(settingsPrefsListener)
            albumPrefs.registerOnSharedPreferenceChangeListener(albumPrefsListener)
            
            loadSettings()
            screenKind = detectScreenKind()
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
                resetQueue()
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

            preloadNextImage()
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
            val active = loadAlbums().filter { it.isInSlideshow && it.imageUris.isNotEmpty() }

            // Albums set for this screen (or both). If none are, show every active album
            // rather than leaving this screen without a wallpaper.
            val forThisScreen = active.filter { it.screen.matches(screenKind) }
            (forThisScreen.ifEmpty { active }).forEach { slideshowImages.addAll(it.imageUris) }
            
            // Don't shuffle here - the shuffle deck is rebuilt by resetQueue, which callers run
            // when the image set has genuinely changed.
        }

        /**
         * The size images should be decoded down to.
         *
         * Split out from the decode itself so a background decode never has to touch
         * [surfaceHolder], which belongs to the main thread.
         */
        private fun currentTargetSize(): Pair<Int, Int> {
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

            // If dimensions are still 0 (surface not ready), use sensible defaults
            if (targetWidth <= 0 || targetHeight <= 0) {
                val displayMetrics = resources.displayMetrics
                targetWidth = maxOf(displayMetrics.widthPixels, 1080)
                targetHeight = maxOf(displayMetrics.heightPixels, 1920)
            }

            return targetWidth to targetHeight
        }

        private fun loadDrawableFromUri(uriString: String): Drawable? {
            val (targetWidth, targetHeight) = currentTargetSize()
            return loadDrawableFromUri(uriString, targetWidth, targetHeight)
        }

        /** Safe to call off the main thread, given dimensions already read from it. */
        private fun loadDrawableFromUri(
            uriString: String,
            targetWidth: Int,
            targetHeight: Int
        ): Drawable? {
            return try {
                val uri = Uri.parse(uriString)

                // Read the entire stream into a byte array first (prevents race condition)
                val imageBytes = contentResolver.openInputStream(uri)?.use { stream ->
                    stream.readBytes()
                } ?: run {
                    Log.e("WallE", "Failed to open input stream for: $uriString")
                    return null
                }

                val bitmap = decodeScaled(imageBytes, targetWidth, targetHeight)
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
                // Free the blur cache, but only on the main thread: drawFrame may be drawing
                // it right now, and this can run on the decode thread.
                handler.post {
                    cachedBlurredBitmap?.recycle()
                    cachedBlurredBitmap = null
                }
                null
            } catch (e: Exception) {
                Log.e("WallE", "Unexpected error loading image: $uriString", e)
                null
            }
        }

        /**
         * Decodes [bytes] no larger than the screen needs.
         *
         * The image is drawn center-cropped, and the surface can rotate or a foldable can
         * switch screens without a re-decode, so it is sized to cover the screen in either
         * orientation: its short side is scaled to the screen's long side, never upscaled.
         * A 50 MP photo then needs ~30 MB instead of ~200 MB.
         */
        private fun decodeScaled(bytes: ByteArray, targetWidth: Int, targetHeight: Int): Bitmap? {
            val longestScreenSide = maxOf(targetWidth, targetHeight, 1)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                // ImageDecoder scales during decode and also applies EXIF rotation.
                val source = android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
                return android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val (w, h) = coverSize(info.size.width, info.size.height, longestScreenSide)
                    if (w != info.size.width || h != info.size.height) decoder.setTargetSize(w, h)
                    // Software pixels: the blur reads them, and hardware bitmaps can't be recycled.
                    decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }

            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) return null

            val (w, h) = coverSize(options.outWidth, options.outHeight, longestScreenSide)

            // Largest power-of-two subsample that stays at or above the wanted size...
            var sample = 1
            while (options.outWidth / (sample * 2) >= w && options.outHeight / (sample * 2) >= h) {
                sample *= 2
            }
            options.inJustDecodeBounds = false
            options.inSampleSize = sample
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null

            // ...then scale the rest of the way, so memory use doesn't depend on power-of-two luck.
            if (decoded.width <= w && decoded.height <= h) return decoded
            val scaled = Bitmap.createScaledBitmap(decoded, w, h, true)
            if (scaled !== decoded) decoded.recycle()
            return scaled
        }

        /** Size whose short side equals [longestScreenSide], keeping aspect; never upscales. */
        private fun coverSize(imageWidth: Int, imageHeight: Int, longestScreenSide: Int): Pair<Int, Int> {
            val shortSide = minOf(imageWidth, imageHeight)
            if (shortSide <= longestScreenSide) return imageWidth to imageHeight
            val scale = longestScreenSide.toDouble() / shortSide
            return maxOf(1, kotlin.math.ceil(imageWidth * scale).toInt()) to
                maxOf(1, kotlin.math.ceil(imageHeight * scale).toInt())
        }

        /**
         * Draw a solid dark background as fallback when no wallpaper image is available.
         * This prevents a black screen with no content and avoids spamming recovery.
         */
        private fun drawFallbackBackground() {
            if (!isSurfaceValid) return
            val holder = surfaceHolder
            var canvas: Canvas? = null
            try {
                canvas = holder.lockCanvas()
                if (canvas != null) {
                    canvas.drawColor(Color.parseColor("#1C1B1F")) // Material You dark surface
                }
            } catch (e: Exception) {
                Log.e("WallE", "drawFallbackBackground error", e)
            } finally {
                if (canvas != null) {
                    try {
                        holder.unlockCanvasAndPost(canvas)
                    } catch (e: Exception) {
                        Log.e("WallE", "drawFallbackBackground unlock error", e)
                    }
                }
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
                // Backoff: if we've already failed several times recently, skip recovery
                val now = System.currentTimeMillis()
                if (recoveryFailCount >= maxRecoveryFailsBeforeCooldown &&
                    (now - lastRecoveryAttemptTime) < recoveryCooldownMs) {
                    // Still in cooldown — draw a solid fallback instead of spamming recovery
                    drawFallbackBackground()
                    return
                }
                lastRecoveryAttemptTime = now
                
                Log.w("WallE", "drawFrame: drawable is null or recycled, attempting recovery...")
                AppLogger.w("drawFrame: attempting drawable recovery")
                
                // Try to reload from saved URI first
                val savedUri = settingsPrefs.getString("current_wallpaper_uri", null)
                if (savedUri != null) {
                    val reloadedDrawable = loadDrawableFromUri(savedUri)
                    if (reloadedDrawable != null) {
                        currentDrawable = reloadedDrawable
                        recoveryFailCount = 0
                        Log.d("WallE", "drawFrame: recovered drawable from saved URI: $savedUri")
                        AppLogger.i("drawFrame: recovered drawable successfully")
                    }
                }
                
                // If still null, try shared state
                if (currentDrawable == null && sharedCurrentImageUri != null) {
                    val reloadedDrawable = loadDrawableFromUri(sharedCurrentImageUri!!)
                    if (reloadedDrawable != null) {
                        currentDrawable = reloadedDrawable
                        recoveryFailCount = 0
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
                            recoveryFailCount = 0
                            Log.d("WallE", "drawFrame: recovered using first slideshow image")
                            AppLogger.i("drawFrame: recovered using first slideshow image")
                        }
                    }
                }
                
                // If still null after all lightweight recovery attempts, draw fallback
                // Don't loop through all images here — drawFrame is called very frequently
                // and loading images from disk is expensive. The next executeScheduledUpdate
                // or visibility change will retry naturally.
                if (currentDrawable == null) {
                    recoveryFailCount++
                    Log.e("WallE", "drawFrame: recovery failed (attempt $recoveryFailCount/$maxRecoveryFailsBeforeCooldown)")
                    AppLogger.e("drawFrame: recovery attempt $recoveryFailCount failed")
                    drawFallbackBackground()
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
                        
                        if (shouldBlur && currentDrawable is BitmapDrawable) {
                            // Apply blur effect - use cached version if available
                            val sourceBitmap = (currentDrawable as BitmapDrawable).bitmap
                            
                            // Check if source bitmap is still valid
                            if (sourceBitmap == null || sourceBitmap.isRecycled) {
                                currentDrawable?.draw(canvas)
                                lastFrameBlurred = false
                            } else {
                                // Also check if cached blur is still valid
                                if (cachedBlurredBitmap == null || cachedBlurredBitmap?.isRecycled == true) {
                                    cachedBlurredBitmap = applyBlur(sourceBitmap, blurStrength)
                                }
                                
                                if (cachedBlurredBitmap != null && cachedBlurredBitmap?.isRecycled == false) {
                                    val blurredDrawable = BitmapDrawable(resources, cachedBlurredBitmap)
                                    blurredDrawable.bounds = bounds
                                    blurredDrawable.draw(canvas)
                                    lastFrameBlurred = true
                                } else {
                                    // Fallback to unblurred if blur failed
                                    currentDrawable?.draw(canvas)
                                    lastFrameBlurred = false
                                }
                            }
                        } else {
                            // Clear cached blur when not needed (unlocked state)
                            if (cachedBlurredBitmap != null) {
                                cachedBlurredBitmap?.recycle()
                                cachedBlurredBitmap = null
                            }
                            currentDrawable?.draw(canvas)
                            lastFrameBlurred = false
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

        private fun loadAlbums(): List<Album> =
            com.radixtrator.wall_e.data.AppStore.loadAlbums(this@MyWallpaperService)

        override fun onTouchEvent(event: MotionEvent) {
            // Touching the home screen proves the phone is unlocked; if a blurred frame is
            // still up because the unlock went unnoticed, replace it right away.
            if (lastFrameBlurred && event.actionMasked == MotionEvent.ACTION_DOWN) {
                val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                if (keyguard?.isKeyguardLocked == false) {
                    isKeyguardGoingAway = true
                    drawFrame()
                }
            }
            // Let GestureDetector handle double-tap detection
            gestureDetector.onTouchEvent(event)
            super.onTouchEvent(event)
        }
        
        private fun skipToNextWallpaper() {
            Log.d("WallE", "skipToNextWallpaper: called (double-tap)")
            
            if (slideshowImages.isEmpty()) {
                Log.w("WallE", "skipToNextWallpaper: No images to skip to")
                return
            }
            
            // Restart timer service to reset the countdown
            WallpaperScheduler.restart(applicationContext)
            // Count the skip as this slot's advance, so a tick already in flight does not
            // immediately skip a second image.
            lastAdvanceAtMs = System.currentTimeMillis()
            Log.d("WallE", "skipToNextWallpaper: Restarted timer service")

            // Load and transition to next wallpaper, preferring the image already decoded — a
            // double-tap should land immediately.
            val preloaded = takePreloaded()
            val nextImageUri = preloaded?.first ?: getNextImage()
            Log.d("WallE", "skipToNextWallpaper: Next image = $nextImageUri")

            sharedCurrentImageUri = nextImageUri // Update shared state
            val newDrawable = preloaded?.second ?: loadDrawableFromUri(nextImageUri)
            if (newDrawable != null) {
                startTransition(newDrawable, nextImageUri)

                // Save the last switch timestamp for double-tap skip
                settingsPrefs.edit()
                    .putLong("last_switch_time", System.currentTimeMillis())
                    .apply()
                Log.d("WallE", "skipToNextWallpaper: Transitioned successfully")
                preloadNextImage()
            } else {
                Log.e("WallE", "skipToNextWallpaper: Failed to load drawable")
            }
            
            // Re-post the on-screen tick against the countdown restart() just set
            startVisibleTicker()
            Log.d("WallE", "skipToNextWallpaper: Schedule complete")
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
            if (action == "android.wallpaper.wakingup") watchForUnlock()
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
                    // Only attempt recovery if we're not in cooldown
                    val now = System.currentTimeMillis()
                    if (recoveryFailCount < maxRecoveryFailsBeforeCooldown ||
                        (now - lastRecoveryAttemptTime) >= recoveryCooldownMs) {
                        Log.w("WallE", "Drawable is null on visibility change, attempting to reload...")
                        AppLogger.w("Visibility changed but drawable is null - attempting recovery")
                        val currentUri = settingsPrefs.getString("current_wallpaper_uri", null)
                        if (currentUri != null) {
                            val reloadedDrawable = loadDrawableFromUri(currentUri)
                            if (reloadedDrawable != null) {
                                currentDrawable = reloadedDrawable
                                recoveryFailCount = 0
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
                }
                
                // Nothing was scheduled while the screen was off, so settle up before drawing —
                // otherwise the first thing the user sees is the image they went to sleep on.
                catchUpIfOverdue()

                // Clear cached blur when becoming visible to ensure fresh state check
                cachedBlurredBitmap?.recycle()
                cachedBlurredBitmap = null
                drawFrame()
                // Multiple delayed redraws to catch keyguard state changes and surface readiness
                handler.postDelayed({ drawFrame() }, 100)
                handler.postDelayed({ drawFrame() }, 250)
                handler.postDelayed({ drawFrame() }, 500)
                handler.postDelayed({ drawFrame() }, 1000)
                // The lock screen may be showing; unblur as soon as it's dismissed.
                watchForUnlock()

                // Drive the slideshow ourselves while on screen; the alarm covers screen-off.
                // scheduleNextUpdate also re-arms the alarm, which is a no-op for an already
                // pending switch and covers the case where the process was just recreated.
                scheduleNextUpdate()
            } else {
                stopVisibleTicker()
                // Reconcile the background timers now rather than letting one more alarm fire
                // into an empty room. If another screen is still showing the wallpaper this
                // leaves the schedule alone; otherwise it stands everything down.
                WallpaperScheduler.start(applicationContext)
                // Going off screen is the ideal moment to pay for the next decode: nothing is
                // waiting on it, and it is what makes the catch-up on unlock instant.
                preloadNextImage()
                drawFrame()
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            super.onSurfaceDestroyed(holder)
            
            // Mark surface as invalid first to prevent any new draws
            isSurfaceValid = false

            // Cancel all pending handler callbacks to prevent drawing on destroyed surface
            handler.removeCallbacksAndMessages(null)

            // An in-flight decode posts its result to a handler we have just drained, so the
            // bitmap would otherwise be stranded until this engine is collected.
            discardPreload()
            
            // Unregister screen state receiver (per-engine)
            try {
                unregisterReceiver(screenStateReceiver)
            } catch (e: Exception) {
                // Receiver might not be registered
            }
            
            // Unregister this engine first
            synchronized(engines) {
                engines.removeAll { it === this }

                // Only cancel timer and unregister global receiver if this was the LAST engine
                if (engines.isEmpty()) {
                    // The alarm schedule is deliberately left armed: the wallpaper service is
                    // torn down and recreated routinely, and re-arming on every surface change
                    // would reset the user's countdown.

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