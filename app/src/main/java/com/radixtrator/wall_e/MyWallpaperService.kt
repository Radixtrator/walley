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
import android.graphics.Matrix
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
import androidx.exifinterface.media.ExifInterface
import com.radixtrator.wall_e.data.Album
import com.radixtrator.wall_e.data.ScreenKind
import java.io.ByteArrayInputStream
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

        /**
         * When each kind of screen last skipped on a double-tap (uptime ms).
         *
         * Shared rather than per engine: Samsung keeps a second, 1x1 engine on the same display,
         * and every tap command reaches both. With a per-engine stamp, one engine skipped from
         * the touch stream and the other from its tap commands, so a double-tap skipped twice.
         */
        private val lastSkipAtByKind = mutableMapOf<ScreenKind, Long>()

        /** How long after a skip further double-taps on the same kind of screen are ignored. */
        private const val SKIP_DEBOUNCE_MS = 500L

        /** Tries per scheduled advance before giving up and backing off. */
        private const val MAX_ADVANCE_ATTEMPTS = 3

        /** Longest a failing slideshow waits between attempts. */
        private const val MAX_FAILURE_BACKOFF_MS = 30 * 60 * 1000L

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
         * The one engine allowed to advance the slideshow for screens of [kind].
         *
         * Two engines can be on screen at once (a preview over the home screen, say), and if
         * both ticked, each would advance the queue and the slideshow would skip. Only this one
         * advances; the others follow it through [MyWallpaperEngine.syncTransitionToOtherEngines].
         * Engines that are not on screen never own the tick — driving one of those means the
         * tick is silently lost while the visible engine keeps showing whatever it had.
         */
        private fun tickOwnerFor(kind: ScreenKind): MyWallpaperEngine? = synchronized(engines) {
            val onScreen = engines.filter { it.screenKind == kind && it.isOnScreen() }
            onScreen.firstOrNull { !it.isPreview } ?: onScreen.firstOrNull()
        }

        /** The tick owner of every kind of screen that currently has one. */
        private fun tickOwners(): List<MyWallpaperEngine> = synchronized(engines) {
            engines.map { it.screenKind }.distinct().mapNotNull { tickOwnerFor(it) }
        }

        /**
         * Helper to notify the WallpaperService that albums have changed.
         * Call this from TimeRuleWorker, LocationRuleService, GeofenceBroadcastReceiver, etc.
         */
        /**
         * Prefs key for the image last shown on [kind] screens. The unsuffixed
         * `current_wallpaper_uri` is whichever screen switched last; a foldable's two screens
         * can show different albums, so the Settings preview reads the one it is on.
         */
        fun currentUriKey(kind: ScreenKind) = "current_wallpaper_uri_${kind.name.lowercase()}"

        /** Prefs key for when [kind] screens last got a new image; see `catchUpIfOverdue`. */
        fun lastSwitchKey(kind: ScreenKind) = "last_switch_time_${kind.name.lowercase()}"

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
        // Copy first: discarding can restart an advance, which must not run under the lock.
        synchronized(engines) { engines.toList() }.forEach { it.discardPreload() }
        Log.d("WallE", "onTrimMemory($level): released preloaded images")
    }

    private inner class MyWallpaperEngine : Engine() {

        private var currentDrawable: Drawable? = null

        /** The image [currentDrawable] was decoded from, so an unchanged image is not re-decoded. */
        private var currentImageUri: String? = null

        // The lock-screen blur of the current image, kept until the image or the strength
        // changes. Building it is the expensive part, and the screen turns on and off far more
        // often than the image changes.
        private var cachedBlurredBitmap: Bitmap? = null
        private var cachedBlurDrawable: BitmapDrawable? = null
        private var cachedBlurSource: Bitmap? = null
        private var cachedBlurStrength = -1f

        private val handler = Handler(Looper.getMainLooper())

        /**
         * Receives finished background decodes. Separate from [handler] on purpose: that one is
         * drained when the surface goes away, and a dropped result would leave its bookkeeping
         * (an advance or preload "in flight") stuck forever.
         */
        private val resultHandler = Handler(Looper.getMainLooper())

        /** Set in [onDestroy]; a decode that finishes after this recycles its bitmap instead. */
        private var engineDestroyed = false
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

        /** The display this engine draws on. */
        private fun engineDisplay(): Display? {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                displayContext?.display?.let { return it }
            }
            @Suppress("DEPRECATION")
            return (getSystemService(Context.WINDOW_SERVICE) as? android.view.WindowManager)?.defaultDisplay
        }

        /**
         * Measured from the display itself, not from Resources: a foldable's cover and main
         * panels are often one logical display that changes size, and the Resources metrics
         * lag behind a fold. Reading them right after one classified the cover screen with the
         * main screen's size, so it played the main screen's albums.
         */
        private fun detectScreenKind(): ScreenKind {
            val display = engineDisplay()
            val metrics = android.util.DisplayMetrics()
            if (display != null) {
                @Suppress("DEPRECATION")
                display.getRealMetrics(metrics)
            } else {
                metrics.setTo(resources.displayMetrics)
            }
            return ScreenDetector.classify(
                this@MyWallpaperService, display?.displayId ?: Display.DEFAULT_DISPLAY,
                metrics.widthPixels, metrics.heightPixels, metrics.density
            )
        }

        /** Re-checks the screen when the display changes size, i.e. on a fold or unfold. */
        private val displayListener = object : android.hardware.display.DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
            override fun onDisplayChanged(displayId: Int) {
                // Only the engine the user is looking at matters. A hidden one (Samsung keeps
                // the inner screen's engine alive while folded) would otherwise be relabelled
                // as the cover screen it is not showing on, and reload for nothing.
                if (displayId == engineDisplay()?.displayId && isVisible && isSurfaceValid) {
                    refreshScreenKind()
                }
            }
        }

        /**
         * Re-checks the screen (e.g. after a fold) and, if it changed, switches to that screen's
         * albums and its image.
         *
         * This used to go through [reloadAlbums], which keeps the current image whenever the
         * queue did not change. Moving to the other screen's queue never changes it (it already
         * holds that screen's images), so the engine kept showing the old screen's picture —
         * a main-album image on the cover screen — until the next scheduled switch.
         */
        private fun refreshScreenKind() {
            val kind = detectScreenKind()
            if (kind == screenKind) return
            Log.d("WallE", "Engine moved from $screenKind to $kind screen")
            AppLogger.i("Engine moved from $screenKind to $kind screen")
            screenKind = kind

            // Everything in flight was picked from the other screen's queue.
            discardPreload(resumeAdvance = false)
            queueGeneration++
            showToken++
            showPending = false
            lastAdvanceAtMs = 0L
            recoveryFailCount = 0
            consecutiveAdvanceFailures = 0
            retryNotBeforeMs = 0L

            loadSlideshowImages()
            if (slideshowImages.isEmpty()) {
                stopVisibleTicker()
                return
            }
            showImageForScreen()
            preloadNextImage()
        }
        /** The play order for this kind of screen, shared with its other engines. */
        private val queue: SlideshowQueue
            get() = SlideshowQueue.forScreen(this@MyWallpaperService, screenKind)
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

        /** The image a preload has taken off the queue and is still decoding, if any. */
        private var preloadInFlightUri: String? = null

        /** Bumped whenever a preload is discarded, so a decode still running for it is dropped. */
        private var preloadToken = 0

        /**
         * Bumped on every queue reset, so a decode that was already running when the queue
         * changed can be told apart from one that still belongs to it.
         */
        private var queueGeneration = 0

        /** An advance is decoding (or waiting for the preload); a second one must not start. */
        private var advanceInFlight = false

        /** An advance is waiting for the in-flight preload, which is the image due next. */
        private var advanceWhenPreloadLands = false

        /** Scheduled advances that found nothing loadable in a row; drives the backoff. */
        private var consecutiveAdvanceFailures = 0

        /** Scheduled advances are skipped before this time; see [onAdvanceFailed]. */
        private var retryNotBeforeMs = 0L

        /**
         * Bumped whenever an image is installed or a new one requested, so an older decode that
         * finishes late cannot overwrite a newer image.
         */
        private var showToken = 0

        /** An image is being decoded for display; draw the fallback meanwhile, don't "recover". */
        private var showPending = false

        /** A recovery decode is running; see [requestRecovery]. */
        private var recoveryInFlight = false

        /** When this kind of screen last got a new image; see [catchUpIfOverdue]. */
        private fun lastSwitchKey() = lastSwitchKey(screenKind)

        /** Whether this engine can still draw. */
        fun hasLiveSurface(): Boolean = isSurfaceValid

        /** Whether this engine is the one the user is currently looking at. */
        fun isOnScreen(): Boolean = isVisible && isSurfaceValid

        /** Whether this engine advances the slideshow for its kind of screen; see [tickOwnerFor]. */
        private fun isTickOwner(): Boolean = tickOwnerFor(screenKind) === this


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
                override fun onDoubleTap(e: MotionEvent): Boolean = handleDoubleTap()
            })
        }

        // Most launchers don't pass raw touches to the wallpaper; they send an
        // "android.wallpaper.tap" command per tap instead, so double-taps are detected from
        // those too. lastSkipAtByKind stops one double-tap from skipping twice where both
        // arrive, or where several engines on the same screen hear it.
        private var lastTapAtMs = 0L
        private var lastTapX = 0
        private var lastTapY = 0

        private fun onWallpaperTap(x: Int, y: Int) {
            val now = android.os.SystemClock.uptimeMillis()
            val slop = (48 * resources.displayMetrics.density).toInt()
            val isSecondTap = now - lastTapAtMs <= android.view.ViewConfiguration.getDoubleTapTimeout() &&
                kotlin.math.abs(x - lastTapX) <= slop && kotlin.math.abs(y - lastTapY) <= slop
            if (isSecondTap) {
                lastTapAtMs = 0L
                handleDoubleTap()
            } else {
                lastTapAtMs = now
                lastTapX = x
                lastTapY = y
            }
        }

        private fun handleDoubleTap(): Boolean {
            if (!doubleTapEnabled) return false
            // Only allow double-tap skip on the homescreen, not the lockscreen
            val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            if (km?.isKeyguardLocked == true) {
                Log.d("WallE", "Double-tap ignored: device is locked")
                return false
            }
            val now = android.os.SystemClock.uptimeMillis()
            synchronized(lastSkipAtByKind) {
                if (now - (lastSkipAtByKind[screenKind] ?: 0L) < SKIP_DEBOUNCE_MS) return true
                lastSkipAtByKind[screenKind] = now
            }
            // Advance the queue the slideshow ticks from; the other engines on this kind of
            // screen follow it by sync, exactly as for a scheduled switch.
            (tickOwnerFor(screenKind) ?: this).skipToNextWallpaper()
            return true
        }
        
        // Screen state receiver for blur detection (per-engine)
        private val screenStateReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        // Screen turning off - reset unlock flag
                        isKeyguardGoingAway = false
                        Log.d("WallE", "Screen state changed: ${intent.action}, currentDrawable=${currentDrawable != null}")

                        // Recovery decodes in the background (and respects its cooldown).
                        if (currentDrawable == null) requestRecovery()

                        // The blur cache is keyed on the image, so it is reused rather than
                        // rebuilt here. Multiple redraws with delays to catch keyguard state changes
                        drawFrame() // Immediate
                        handler.postDelayed({ drawFrame() }, 100)
                        handler.postDelayed({ drawFrame() }, 300)
                        handler.postDelayed({ drawFrame() }, 500)
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        // Screen on - don't reset flag yet, wait for unlock confirmation
                        Log.d("WallE", "Screen state changed: ${intent.action}, currentDrawable=${currentDrawable != null}")

                        if (currentDrawable == null) requestRecovery()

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
                    // The next image was picked for the old order; pick again.
                    queue.repick()
                    discardPreload()
                    preloadNextImage()
                }
                "double_tap_enabled" -> {
                    loadSettings()
                }
                "blur_lockscreen", "blur_strength" -> {
                    loadSettings()
                    // Clear cached blur if strength changed
                    clearBlurCache()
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
                // Only one engine per kind of screen advances; the rest follow it by sync and
                // just keep an eye on the deadline in case they become the owner.
                if (isTickOwner()) {
                    executeScheduledUpdate()
                    // With nothing to show there is no countdown to keep; scheduleNextUpdate
                    // restarts the ticker once images come back.
                    if (slideshowImages.isEmpty()) return
                    // An advance still decoding re-posts the ticker when it lands, against the
                    // deadline it has just moved.
                    if (advanceInFlight) return
                }
                // Re-read the shared deadline rather than assuming a whole interval: the alarm
                // may have advanced the slideshow while we were off screen.
                handler.postDelayed(this, nextTickDelayMs().coerceAtLeast(1_000L))
            }
        }

        /**
         * What is left of the shared countdown, or of the failure backoff if that is longer.
         *
         * The backoff is kept here as well as pushed into the deadline because
         * [WallpaperScheduler.remainingMs] pulls any deadline more than one interval away back in.
         */
        private fun nextTickDelayMs(): Long = maxOf(
            WallpaperScheduler.remainingMs(applicationContext),
            retryNotBeforeMs - System.currentTimeMillis()
        )

        /**
         * (Re)posts the on-screen tick for whatever is left of the shared countdown.
         *
         * Posting a whole interval here is what used to stall the slideshow: this runs on every
         * visibility change, so on a phone that is picked up and put down the countdown restarted
         * long before it could elapse.
         */
        private fun startVisibleTicker() {
            handler.removeCallbacks(visibleTickRunnable)
            if (isVisible && isSurfaceValid && slideshowImages.isNotEmpty()) {
                handler.postDelayed(visibleTickRunnable, nextTickDelayMs())
            }
        }

        private fun stopVisibleTicker() {
            handler.removeCallbacks(visibleTickRunnable)
        }

        /** Called by the on-screen ticker, and by the alarm/backstop through the global receiver. */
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
            // Backing off after nothing could be loaded; a double-tap or album change still works.
            if (now < retryNotBeforeMs) {
                Log.d("WallE", "executeScheduledUpdate: backing off after failures")
                return
            }
            lastAdvanceAtMs = now

            if (slideshowImages.isEmpty()) {
                Log.w("WallE", "executeScheduledUpdate: No images in slideshow, reloading...")
                // Try reloading the slideshow images - they might have been cleared temporarily
                loadSlideshowImages()
                if (slideshowImages.isNotEmpty()) {
                    Log.d("WallE", "executeScheduledUpdate: Found ${slideshowImages.size} images after reload")
                    scheduleNextUpdate()
                } else {
                    Log.w("WallE", "executeScheduledUpdate: Still no images after reload")
                }
                return
            }

            // A broken current image is recovered in the background; it does not hold up the
            // advance, which replaces it anyway.
            if (drawableNeedsRecovery()) requestRecovery()

            advanceSlideshow()
        }

        /**
         * Moves to the next image without ever decoding on the main thread.
         *
         * Usually the next image is already decoded and waiting (see [preloadNextImage]), which
         * makes this a pointer swap. If that preload is still decoding, it *is* the image due
         * next, so we wait for it rather than decode it a second time.
         */
        private fun advanceSlideshow() {
            if (slideshowImages.isEmpty() || advanceInFlight) return
            val next = queue.peek(randomOrder) ?: return

            if (preloadedUri == next) {
                takePreloaded()?.let { (uri, drawable) ->
                    queue.markShown(uri)
                    onAdvanced(uri, drawable)
                    return
                }
            }

            if (preloadInFlightUri == next) {
                advanceInFlight = true
                advanceWhenPreloadLands = true
                return
            }

            // Whatever was preloaded is no longer the image due next (the albums changed).
            discardPreload(resumeAdvance = false)
            tryAdvance(minOf(MAX_ADVANCE_ATTEMPTS, slideshowImages.size))
        }

        /** Decodes the image due next in the background and shows it. */
        private fun tryAdvance(attemptsLeft: Int) {
            val uri = queue.peek(randomOrder) ?: return
            advanceInFlight = true
            val generation = queueGeneration
            decodeAsync(listOf(uri)) { _, drawable ->
                if (generation != queueGeneration) {
                    // The image set changed underneath us; whoever reset the queue shows the
                    // new set's first image, so this one is stale.
                    recycleDrawable(drawable)
                    advanceInFlight = false
                    startVisibleTicker()
                    return@decodeAsync
                }
                // Shown, or unreadable and passed over: either way this round is done with it.
                queue.markShown(uri)
                when {
                    drawable != null -> {
                        advanceInFlight = false
                        onAdvanced(uri, drawable)
                    }
                    attemptsLeft > 1 -> {
                        Log.e("WallE", "Failed to load ${AppLogger.redact(uri)}, trying next image...")
                        tryAdvance(attemptsLeft - 1)
                    }
                    else -> {
                        advanceInFlight = false
                        onAdvanceFailed()
                    }
                }
            }
        }

        private fun onAdvanced(uri: String, drawable: Drawable) {
            consecutiveAdvanceFailures = 0
            retryNotBeforeMs = 0L
            showNewImage(uri, drawable)
            Log.d("WallE", "Successfully loaded and transitioned to: ${AppLogger.redact(uri)}")
            AppLogger.i("Auto-switched to: ${AppLogger.redact(uri)}")

            // Roll the shared deadline forward now that this slot is spent, so every
            // timing source lines up on the same next due time.
            WallpaperScheduler.scheduleNext(applicationContext)
            startVisibleTicker()

            // Get the following image ready while nothing is waiting on it.
            preloadNextImage()
        }

        /**
         * Nothing could be loaded: keep the current image, and push the deadline out.
         *
         * Leaving the deadline where it was meant the on-screen ticker retried every second or
         * so, forever, whenever every image had become unreadable (a revoked permission, say).
         * The backoff doubles per failure from the interval (at least 30 s) up to 30 minutes.
         * An album change resets it, since that restarts the countdown anyway.
         */
        private fun onAdvanceFailed() {
            consecutiveAdvanceFailures++
            val base = maxOf(slideshowInterval, 30_000L)
            val shift = (consecutiveAdvanceFailures - 1).coerceIn(0, 6)
            val backoff = maxOf(slideshowInterval, minOf(base shl shift, MAX_FAILURE_BACKOFF_MS))
            Log.e("WallE", "No image could be loaded, keeping current wallpaper; retry in ${backoff}ms")
            AppLogger.w("Failed to load a new wallpaper ($consecutiveAdvanceFailures in a row), retrying in ${backoff / 1000}s")
            retryNotBeforeMs = System.currentTimeMillis() + backoff
            WallpaperScheduler.postpone(applicationContext, backoff)
            startVisibleTicker()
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
            // Another engine on this kind of screen does the advancing; we follow it.
            if (!isTickOwner()) return

            // Measured per kind of screen. With one shared timestamp, a foldable's main screen
            // advancing kept resetting it, so the cover screen never counted as overdue and
            // stayed on the same image indefinitely (and vice versa).
            val lastSwitchAt = settingsPrefs.getLong(lastSwitchKey(), 0L)
            if (lastSwitchAt == 0L) {
                // Never stamped for this screen: nothing owed on a fresh install, but after an
                // upgrade from the shared timestamp this screen's age is unknown, so switch now.
                if (settingsPrefs.getLong("last_switch_time", 0L) == 0L) return
            } else {
                val overdueBy = System.currentTimeMillis() - lastSwitchAt
                if (overdueBy < slideshowInterval) return
            }

            AppLogger.i("$screenKind wallpaper overdue on becoming visible, catching up")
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
            val queueChanged = loadSlideshowImages()

            // Reset recovery cooldown and failure backoff since album data changed
            recoveryFailCount = 0
            consecutiveAdvanceFailures = 0
            retryNotBeforeMs = 0L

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
            // Anything preloaded or decoding may be from the set we just left.
            discardPreload(resumeAdvance = false)
            queueGeneration++

            // Every engine on this screen lands here for the same change; the first one moved
            // the shared queue on, and the rest follow its image by sync.
            val current = currentImageUri
            if (!queueChanged || (current != null && queue.contains(current))) {
                // Still showing a picture from the set (an album was edited, say): keep it and
                // its countdown, and just line up the next one from the new set.
                startVisibleTicker()
                preloadNextImage()
                return
            }

            // Show the first image of the new album set once it is decoded; the old image stays
            // on screen until then.
            val firstImageUri = queue.peek(randomOrder) ?: return
            queue.markShown(firstImageUri)
            showImageAsync(
                firstImageUri,
                onFailure = { AppLogger.e("Failed to load first image of the new album set") },
                onSuccess = { drawable ->
                    // showNewImage persists current_wallpaper_uri, so a later recovery cannot
                    // resurrect an image from the album set we just left.
                    showNewImage(firstImageUri, drawable)
                    AppLogger.i("Switched to new album set")
                }
            )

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

        /** Shows a newly chosen image on this engine and tells the same kind of screen about it. */
        private fun showNewImage(uri: String, drawable: Drawable) {
            sharedCurrentImageUri = uri
            startTransition(drawable, uri)
        }

        private fun startTransition(newDrawable: Drawable, imageUri: String) {
            Log.d("WallE", "Starting transition to: ${AppLogger.redact(imageUri)}")

            installDrawable(imageUri, newDrawable)

            // Save current wallpaper URI, and when this image went up: catchUpIfOverdue measures
            // from last_switch_time, so leaving it stale skipped the new image the moment the
            // wallpaper became visible.
            settingsPrefs.edit()
                .putString("current_wallpaper_uri", imageUri)
                .putString(currentUriKey(screenKind), imageUri)
                .putLong("last_switch_time", System.currentTimeMillis())
                .putLong(lastSwitchKey(), System.currentTimeMillis())
                .apply()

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

        /**
         * Makes [drawable] the image this engine draws. Main thread only.
         *
         * The previous drawable is left to the garbage collector rather than recycled: it may
         * still be mid-draw in a posted frame, and recycling it there is a black screen.
         */
        private fun installDrawable(uri: String, drawable: Drawable) {
            showToken++ // anything older that is still decoding must not overwrite this
            showPending = false
            currentDrawable = drawable
            currentImageUri = uri
            recoveryFailCount = 0
            clearBlurCache()
        }

        private fun syncTransitionToOtherEngines() {
            // Copy under the lock, act outside it: syncing starts decodes, and nothing should
            // wait on the engines lock while that happens.
            val others = synchronized(engines) {
                // Mirror onto other engines on the same kind of screen; a cover screen with its
                // own albums keeps its own image.
                engines.filter { it !== this && it.screenKind == screenKind }
            }
            others.forEach { it.syncFromSharedState() }
        }

        /** Catches up with the image another engine on this kind of screen is showing. */
        private fun syncFromSharedState() {
            val uri = sharedCurrentImageUri ?: return
            if (uri == currentImageUri && !drawableNeedsRecovery()) {
                if (isVisible) drawFrame()
                return
            }
            showImageAsync(
                uri,
                onFailure = { Log.e("WallE", "Failed to sync drawable from shared state: ${AppLogger.redact(uri)}") },
                onSuccess = { drawable ->
                    installDrawable(uri, drawable)
                    // Also persist to preferences for recovery on service restart
                    settingsPrefs.edit()
                        .putString("current_wallpaper_uri", uri)
                        .putString(currentUriKey(screenKind), uri)
                        .apply()
                    if (isVisible) drawFrame()
                }
            )
        }

        /**
         * Decodes the first of [candidates] that loads, on [decodeExecutor], and hands it to
         * [onResult] on the main thread — or (null, null) if none did.
         *
         * If the engine has been destroyed by then, the bitmap is recycled and [onResult] is
         * not called. Otherwise [onResult] owns the drawable and must recycle it if unused.
         */
        private fun decodeAsync(candidates: List<String>, onResult: (String?, Drawable?) -> Unit) {
            val (targetWidth, targetHeight) = currentTargetSize()
            decodeExecutor.execute {
                var loadedUri: String? = null
                var drawable: Drawable? = null
                for (candidate in candidates) {
                    drawable = loadDrawableFromUri(candidate, targetWidth, targetHeight)
                    if (drawable != null) {
                        loadedUri = candidate
                        break
                    }
                }
                resultHandler.post {
                    if (engineDestroyed) {
                        recycleDrawable(drawable)
                        return@post
                    }
                    onResult(loadedUri, drawable)
                }
            }
        }

        /**
         * Decodes [uri] in the background to be shown. The current drawable stays on screen
         * meanwhile (or the fallback background, if there is none yet). A newer request or an
         * installed image supersedes this one, in which case the result is dropped.
         *
         * [onSuccess] must install the drawable (via [installDrawable] or [showNewImage]).
         */
        private fun showImageAsync(
            uri: String,
            onFailure: () -> Unit,
            onSuccess: (Drawable) -> Unit
        ) {
            val token = ++showToken
            showPending = true
            decodeAsync(listOf(uri)) { _, drawable ->
                if (token != showToken) {
                    recycleDrawable(drawable)
                    return@decodeAsync
                }
                showPending = false
                if (drawable == null) {
                    onFailure()
                    // Nothing new to show; make sure the screen is not left blank.
                    if (currentDrawable == null) drawFrame()
                    return@decodeAsync
                }
                onSuccess(drawable)
            }
        }

        private fun drawableNeedsRecovery(): Boolean {
            val drawable = currentDrawable ?: return true
            return drawable is BitmapDrawable && drawable.bitmap?.isRecycled == true
        }

        /**
         * Reloads a lost or recycled current image in the background.
         *
         * Tries the saved image, then the one shared with other screens, then the first of the
         * slideshow, in a single background task. Respects a cooldown after repeated failures,
         * since this is reached from drawFrame and screen events, which come thick and fast.
         */
        private fun requestRecovery() {
            if (recoveryInFlight || showPending || !::settingsPrefs.isInitialized) return
            val now = System.currentTimeMillis()
            if (recoveryFailCount >= maxRecoveryFailsBeforeCooldown &&
                (now - lastRecoveryAttemptTime) < recoveryCooldownMs) return
            lastRecoveryAttemptTime = now

            // This screen's own image first: the unsuffixed key may be the other screen's,
            // from an album this one does not show.
            val savedUri = settingsPrefs.getString(currentUriKey(screenKind), null)
                ?: settingsPrefs.getString("current_wallpaper_uri", null)
            val sharedUri = sharedCurrentImageUri
            val firstUri = slideshowImages.firstOrNull()
            val candidates = listOfNotNull(savedUri, sharedUri, firstUri).distinct()
            if (candidates.isEmpty()) {
                recoveryFailCount++
                return
            }

            Log.w("WallE", "Drawable missing or recycled, recovering in the background...")
            AppLogger.w("Attempting drawable recovery")
            recoveryInFlight = true
            val token = showToken
            decodeAsync(candidates) { uri, drawable ->
                recoveryInFlight = false
                if (token != showToken) {
                    // A newer image was installed or requested meanwhile; it wins.
                    recycleDrawable(drawable)
                    return@decodeAsync
                }
                if (uri == null || drawable == null) {
                    recoveryFailCount++
                    Log.e("WallE", "Recovery failed (attempt $recoveryFailCount/$maxRecoveryFailsBeforeCooldown)")
                    AppLogger.e("Drawable recovery attempt $recoveryFailCount failed")
                    drawFrame() // fallback background, and another try unless cooling down
                    return@decodeAsync
                }
                installDrawable(uri, drawable)
                if (uri != savedUri && uri != sharedUri) {
                    // Fell back to the first slideshow image: make it the current one.
                    sharedCurrentImageUri = uri
                    settingsPrefs.edit()
                        .putString("current_wallpaper_uri", uri)
                        .putString(currentUriKey(screenKind), uri)
                        .apply()
                }
                AppLogger.i("Recovered drawable successfully")
                drawFrame()
            }
        }

        private fun recycleDrawable(drawable: Drawable?) {
            (drawable as? BitmapDrawable)?.bitmap?.recycle()
        }

        private fun clearBlurCache() {
            cachedBlurredBitmap?.recycle()
            cachedBlurredBitmap = null
            cachedBlurDrawable = null
            cachedBlurSource = null
            cachedBlurStrength = -1f
        }

        /** The blurred version of [source] at the current strength, built only if not cached. */
        private fun blurredDrawableFor(source: Bitmap): BitmapDrawable? {
            val cached = cachedBlurredBitmap
            if (cached != null && !cached.isRecycled &&
                cachedBlurSource === source && cachedBlurStrength == blurStrength
            ) {
                return cachedBlurDrawable
            }
            clearBlurCache()
            val blurred = applyBlur(source, blurStrength)
            cachedBlurredBitmap = blurred
            cachedBlurSource = source
            cachedBlurStrength = blurStrength
            // Smaller than the source: drawn scaled up into the same bounds.
            cachedBlurDrawable = BitmapDrawable(resources, blurred)
            return cachedBlurDrawable
        }

        /**
         * Decodes the image due next, so that showing it costs a pointer swap and not a disk read.
         *
         * Decoding is only expensive at the moment it happens to be needed: the wallpaper coming
         * back on screen. Doing it there put a full read-and-decode on the main thread at unlock,
         * which read as the previous image sitting on screen for a beat before it changed. So we
         * pay the cost while nobody is waiting, on a background thread, instead.
         *
         * This only looks at the queue ([SlideshowQueue.peek]); the image is used up when it is
         * shown. Several engines on one screen can preload the same image without any of them
         * taking it from the others.
         */
        private fun preloadNextImage() {
            // With a single image there is nothing to move on to, so a preload would just be a
            // second copy of what is already on screen.
            if (slideshowImages.size < 2 || engineDestroyed) return
            // An advance decoding its own pick owns the next image until it lands.
            if (advanceInFlight) return
            val uri = queue.peek(randomOrder) ?: return
            if (uri == preloadedUri || uri == preloadInFlightUri) return
            // Preloaded for an order or album set that has since changed.
            discardPreload(resumeAdvance = false)

            val generation = queueGeneration
            val token = ++preloadToken
            preloadInFlightUri = uri

            decodeAsync(listOf(uri)) { _, drawable ->
                // Discarded or reset while decoding: this image is no longer the one due next.
                if (token != preloadToken || generation != queueGeneration) {
                    recycleDrawable(drawable)
                    return@decodeAsync
                }
                preloadInFlightUri = null
                val advanceWaiting = advanceWhenPreloadLands
                advanceWhenPreloadLands = false

                if (drawable == null) {
                    // Unreadable. A waiting advance passes over it and moves on to the next.
                    if (advanceWaiting) {
                        queue.markShown(uri)
                        advanceInFlight = false
                        tryAdvance(minOf(MAX_ADVANCE_ATTEMPTS, slideshowImages.size) - 1)
                    }
                    return@decodeAsync
                }

                if (advanceWaiting) {
                    advanceInFlight = false
                    queue.markShown(uri)
                    onAdvanced(uri, drawable)
                    return@decodeAsync
                }

                preloadedUri = uri
                preloadedDrawable = drawable
                Log.d("WallE", "Preloaded next image: ${AppLogger.redact(uri)}")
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

        /**
         * Drops the preload — when the next image changes, when the surface goes, or when the
         * system asks for memory back. The queue is untouched: a preload never took its image.
         *
         * An advance that was waiting for the preload starts over on its own unless
         * [resumeAdvance] is false, for callers that are about to show something themselves.
         */
        fun discardPreload(resumeAdvance: Boolean = true) {
            recycleDrawable(preloadedDrawable)
            preloadedDrawable = null
            preloadedUri = null
            if (preloadInFlightUri != null) {
                preloadToken++ // the decode still running for it must not install itself
                preloadInFlightUri = null
            }

            if (advanceWhenPreloadLands) {
                advanceWhenPreloadLands = false
                advanceInFlight = false
                if (resumeAdvance && isSurfaceValid && !engineDestroyed) advanceSlideshow()
                else startVisibleTicker()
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
            // The blur cache is keyed on the image, not the surface, and is drawn into whatever
            // bounds the new size gives, so it survives a rotation.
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
                                    // One engine per kind of screen advances its queue;
                                    // syncTransitionToOtherEngines mirrors the result onto other
                                    // screens of that kind. With nothing on screen we skip the
                                    // decode entirely — catchUpIfOverdue picks it up when the
                                    // wallpaper reappears. Engines are copied out of the lock
                                    // first, so nothing runs while holding it.
                                    val targets = tickOwners()
                                    if (targets.isEmpty()) {
                                        Log.d("WallE", "Nothing on screen, deferring to catch-up")
                                    }
                                    targets.forEach { it.executeScheduledUpdate() }
                                }
                                ACTION_ALBUMS_CHANGED -> {
                                    Log.d("WallE", "Global receiver: Albums changed (rule triggered)")
                                    // Every engine keeps its own image list, and reloadAlbums is
                                    // a no-op when the set is unchanged, so tell them all.
                                    synchronized(engines) {
                                        engines.filter { it.hasLiveSurface() }
                                    }.forEach { it.reloadAlbums() }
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

            (getSystemService(Context.DISPLAY_SERVICE) as? android.hardware.display.DisplayManager)
                ?.registerDisplayListener(displayListener, handler)

            if (slideshowImages.isNotEmpty()) showImageForScreen()

            preloadNextImage()
            drawFrame()
        }

        /**
         * Shows the image that belongs on this engine's kind of screen: the one another engine
         * on it already shows, else the one it showed last, else the next off its queue.
         *
         * Images are decoded in the background. Until one lands, drawFrame keeps showing what
         * this engine already had or the fallback background.
         */
        private fun showImageForScreen() {
            val sharedUri = sharedCurrentImageUri
            if (sharedUri != null && queue.contains(sharedUri)) {
                // Sync with the wallpaper already up on this kind of screen
                if (sharedUri == currentImageUri && !drawableNeedsRecovery()) {
                    drawFrame() // a recreated surface for the image we already hold
                } else {
                    showImageAsync(
                        sharedUri,
                        onFailure = {
                            Log.e("WallE", "Failed to load shared wallpaper on surface created, using next image")
                            showFirstImage()
                        },
                        onSuccess = { drawable ->
                            installDrawable(sharedUri, drawable)
                            drawFrame()
                        }
                    )
                }
                // Resumes the running countdown; a no-op if it is already armed.
                scheduleNextUpdate()
            } else {
                // First engine on this screen since the process started. Put back the picture
                // that was up rather than moving on: the process is killed and restarted all
                // the time, and each restart used to cost an image (catchUpIfOverdue still
                // advances if it is due).
                val savedUri = settingsPrefs.getString(currentUriKey(screenKind), null)
                if (savedUri != null && queue.contains(savedUri)) {
                    queue.adoptOnScreen(savedUri)
                    sharedCurrentImageUri = savedUri
                    showImageAsync(
                        savedUri,
                        onFailure = { showFirstImage() },
                        onSuccess = { drawable ->
                            installDrawable(savedUri, drawable)
                            drawFrame()
                        }
                    )
                } else {
                    showFirstImage()
                }
                scheduleNextUpdate()
            }
        }

        /**
         * Shows the next image off the queue as a fresh start, once it is decoded.
         *
         * It is a newly shown image, so it gets a full interval: showNewImage stamps
         * last_switch_time (otherwise catchUpIfOverdue skipped it as soon as the wallpaper became
         * visible) and the countdown restarts (otherwise an old, overdue deadline did the same).
         */
        private fun showFirstImage() {
            val firstImageUri = queue.peek(randomOrder) ?: return
            queue.markShown(firstImageUri)
            sharedCurrentImageUri = firstImageUri
            showImageAsync(
                firstImageUri,
                onFailure = { Log.e("WallE", "Failed to load first image: ${AppLogger.redact(firstImageUri)}") },
                onSuccess = { drawable ->
                    showNewImage(firstImageUri, drawable)
                    WallpaperScheduler.restart(applicationContext)
                    startVisibleTicker()
                    preloadNextImage()
                }
            )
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

        /**
         * Re-reads which images this screen plays and hands them to the shared queue. Returns
         * whether that changed the queue, which is true for only the first engine on a screen
         * to see a change.
         */
        private fun loadSlideshowImages(): Boolean {
            slideshowImages.clear()
            val albums = loadAlbums()
            val active = albums.filter { it.isInSlideshow && it.imageUris.isNotEmpty() }

            // Albums set for this screen (or both). If none are, show every active album
            // rather than leaving this screen without a wallpaper.
            val forThisScreen = active.filter { it.screen.matches(screenKind) }
            (forThisScreen.ifEmpty { active }).forEach { slideshowImages.addAll(it.imageUris) }
            
            // The same picture in two albums is still one picture, shown once a round.
            val distinct = slideshowImages.distinct()
            slideshowImages.clear()
            slideshowImages.addAll(distinct)

            val known = albums.flatMapTo(HashSet()) { it.imageUris }
            return queue.setImages(slideshowImages, known)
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

        /**
         * Reads and decodes an image. Runs on [decodeExecutor] (see [decodeAsync]), never on
         * the main thread, given dimensions already read from it.
         */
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
                    Log.e("WallE", "Failed to open input stream for: ${AppLogger.redact(uriString)}")
                    return null
                }

                val bitmap = decodeScaled(imageBytes, targetWidth, targetHeight)
                if (bitmap == null) {
                    Log.e("WallE", "Failed to decode bitmap from: ${AppLogger.redact(uriString)}")
                    return null
                }

                BitmapDrawable(resources, bitmap)
            } catch (e: IOException) {
                Log.e("WallE", "IOException loading image: ${AppLogger.redact(uriString)}", e)
                null
            } catch (e: OutOfMemoryError) {
                Log.e("WallE", "OutOfMemoryError loading image: ${AppLogger.redact(uriString)}", e)
                // Free the blur cache, but only on the main thread: drawFrame may be drawing
                // it right now, and this can run on the decode thread.
                resultHandler.post { clearBlurCache() }
                null
            } catch (e: Exception) {
                Log.e("WallE", "Unexpected error loading image: ${AppLogger.redact(uriString)}", e)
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
            val scaled = if (decoded.width <= w && decoded.height <= h) {
                decoded
            } else {
                Bitmap.createScaledBitmap(decoded, w, h, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            }

            // BitmapFactory ignores EXIF, so a portrait phone photo would come out sideways.
            // Rotating after scaling is cheaper, and the cover size is the same either way.
            return applyExifOrientation(scaled, readExifOrientation(bytes))
        }

        private fun readExifOrientation(bytes: ByteArray): Int = try {
            ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
            )
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        /** Rotates/flips [bitmap] upright per an EXIF orientation, recycling the original. */
        private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    matrix.setRotate(90f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    matrix.setRotate(-90f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
                else -> return bitmap
            }
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) bitmap.recycle()
            return rotated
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
            
            // Nothing drawable: show the fallback background, and have the image reloaded in
            // the background (unless one is already on its way, or recovery is cooling down).
            // This used to decode right here, on the main thread, from every frame.
            if (drawableNeedsRecovery()) {
                requestRecovery()
                drawFallbackBackground()
                return
            }

            val holder = surfaceHolder
            var canvas: Canvas? = null
            try {
                canvas = holder.lockCanvas()
                if (canvas != null) {
                    // Successfully locked canvas - reset retry counter
                    drawRetryCount = 0

                    //draw black canvas to clear previous wallpaper
                    canvas.drawColor(Color.BLACK);
                    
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
                                // Built once per image and strength, then reused. It is smaller
                                // than the source and is scaled up into the same bounds.
                                val blurredDrawable = blurredDrawableFor(sourceBitmap)
                                
                                if (blurredDrawable != null && !blurredDrawable.bitmap.isRecycled) {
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
                            // The blur cache is kept: the next lock reuses it.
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

            // Same path as a scheduled advance: the preloaded image if it is ready (a double-tap
            // should land immediately), the in-flight preload if it is still decoding, and a
            // background decode otherwise. An advance already under way is the skip.
            advanceSlideshow()

            // Re-post the on-screen tick against the countdown restart() just set; an advance
            // still decoding re-posts it itself when it lands.
            if (!advanceInFlight) startVisibleTicker()
            Log.d("WallE", "skipToNextWallpaper: Schedule complete")
        }

        override fun onCommand(action: String?, x: Int, y: Int, z: Int, extras: android.os.Bundle?, resultRequested: Boolean): android.os.Bundle? {
            Log.d("WallE", "onCommand: action=$action")
            if (action == android.app.WallpaperManager.COMMAND_TAP) onWallpaperTap(x, y)
            
            // Detect when keyguard is going away (unlocking)
            if (action == "android.wallpaper.keyguardgoingaway") {
                isKeyguardGoingAway = true
                // drawFrame below now draws sharp; the blur stays cached for the next lock.
                Log.d("WallE", "Keyguard going away - dropping blur")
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
                // Backstop for a fold whose surface and display callbacks came before the display
                // settled: check which screen this is before showing anything on it.
                if (isSurfaceValid && ::settingsPrefs.isInitialized) refreshScreenKind()

                // If the drawable is missing, reload it in the background (respects cooldown).
                if (currentDrawable == null) {
                    AppLogger.w("Visibility changed but drawable is null - attempting recovery")
                    requestRecovery()
                }

                // Nothing was scheduled while the screen was off, so settle up before drawing —
                // otherwise the first thing the user sees is the image they went to sleep on.
                catchUpIfOverdue()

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

            // A whole screen-sized bitmap held for a surface that is gone. Its queue slot goes
            // back, and a decode still running for it recycles its result when it lands.
            discardPreload()
            
            (getSystemService(Context.DISPLAY_SERVICE) as? android.hardware.display.DisplayManager)
                ?.unregisterDisplayListener(displayListener)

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

        override fun onDestroy() {
            // From here on, a decode that finishes recycles its bitmap rather than parking it
            // in an engine nobody will draw again.
            engineDestroyed = true
            handler.removeCallbacksAndMessages(null)
            discardPreload(resumeAdvance = false)
            clearBlurCache()
            synchronized(engines) { engines.removeAll { it === this } }
            super.onDestroy()
        }
    }
}
