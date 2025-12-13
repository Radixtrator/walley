# Timer Double-Tap Fix - Final Solution

## The Problem

When double-tapping to skip wallpapers, the timer wasn't resetting properly, causing rapid-fire wallpaper changes:
- User double taps → wallpaper changes
- Timer fires immediately after (or very soon) → wallpaper changes again unexpectedly
- This happened because multiple timer instances were scheduled

## Root Cause

Each wallpaper engine had its own `updateImageRunnable` instance. When calling:
```kotlin
sharedHandler.removeCallbacks(updateImageRunnable)
```

It only removed callbacks for THAT specific runnable instance, not all of them. So if:
1. Engine A scheduled a timer with its `updateImageRunnable`
2. User double-tapped on Engine B
3. Engine B called `removeCallbacks(updateImageRunnable)` - but this only removed Engine B's runnable
4. Engine A's runnable was still scheduled and would fire!

## The Solution

### Single Shared Runnable Instance

Created ONE shared runnable instance in the companion object that ALL engines use:

```kotlin
companion object {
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
```

### Execution Method

Each engine has a method that the shared runnable calls:

```kotlin
fun executeScheduledUpdate() {
    if (slideshowImages.isNotEmpty()) {
        // Load the new wallpaper and start transition animation
        val nextImageUri = getNextImage()
        sharedCurrentImageUri = nextImageUri
        val newDrawable = loadDrawableFromUri(nextImageUri)
        if (newDrawable != null) {
            startTransition(newDrawable)
        }
        
        // Restart the timer after wallpaper change animation is complete
        scheduleNextUpdate()
    }
}
```

### Simplified scheduleNextUpdate()

Now there's only ONE runnable to manage:

```kotlin
private fun scheduleNextUpdate() {
    // ALWAYS remove any existing callbacks first
    // Since there's only ONE sharedUpdateImageRunnable, this removes ALL pending timers
    sharedHandler.removeCallbacks(sharedUpdateImageRunnable)
    
    // Schedule a fresh timer if we have images
    if (slideshowImages.isNotEmpty()) {
        sharedHandler.postDelayed(sharedUpdateImageRunnable, slideshowInterval)
    }
}
```

### Double-Tap Behavior

When user double-taps:

```kotlin
private fun skipToNextWallpaper() {
    if (slideshowImages.isEmpty()) return
    
    // Cancel THE timer (there's only one!)
    sharedHandler.removeCallbacks(sharedUpdateImageRunnable)
    handler.removeCallbacks(animationRunnable)
    
    // Load and transition to next wallpaper
    val nextImageUri = getNextImage()
    sharedCurrentImageUri = nextImageUri
    val newDrawable = loadDrawableFromUri(nextImageUri)
    if (newDrawable != null) {
        startTransition(newDrawable)
    }
    
    // Restart the timer from NOW (fresh full interval countdown)
    scheduleNextUpdate()
}
```

## How It Works Now

### Scenario 1: Normal Operation
1. Timer scheduled for 30 seconds
2. 30 seconds pass
3. `sharedUpdateImageRunnable` fires → calls `executeScheduledUpdate()`
4. Wallpaper changes with smooth fade
5. `scheduleNextUpdate()` called → removes old callback, posts new 30-second timer
6. Repeat

### Scenario 2: Double-Tap
1. Timer scheduled for 30 seconds (10 seconds have passed)
2. User double-taps
3. `skipToNextWallpaper()` calls `removeCallbacks(sharedUpdateImageRunnable)` → **cancels the timer**
4. Wallpaper changes immediately with smooth fade
5. `scheduleNextUpdate()` called → posts **fresh 30-second timer** starting from NOW
6. No rapid-fire changes!

### Scenario 3: Foldable Device
1. Inner screen has timer scheduled
2. User opens device → outer screen activates
3. New engine created, joins engines list
4. Same shared timer keeps running
5. When timer fires, `engines.firstOrNull()` gets an engine (could be inner or outer)
6. All engines sync via `syncTransitionToOtherEngines()`
7. Both screens show same wallpaper with synchronized animation

### Scenario 4: Settings Change
1. Timer scheduled
2. User changes interval from 30s to 60s
3. `settingsPrefsListener` calls `removeCallbacks(sharedUpdateImageRunnable)` → cancels old timer
4. `scheduleNextUpdate()` posts new timer with 60-second interval
5. No duplicate timers

## Key Benefits

✅ **Only ONE timer at a time** - Impossible to have multiple timers racing  
✅ **Atomic timer cancellation** - `removeCallbacks()` actually removes THE timer  
✅ **Double-tap fully resets timer** - Full interval countdown starts fresh  
✅ **Works across multiple engines** - Foldable devices work correctly  
✅ **Survives screen switches** - Timer persists when folding/unfolding  
✅ **Clean state management** - No flags or complex state tracking needed  

## Testing

### Test 1: Double-Tap Reset
1. Set interval to 10 seconds
2. Wait 8 seconds
3. Double-tap to skip
4. Wait - next change should happen 10 seconds after the double-tap, not 2 seconds

### Test 2: Multiple Double-Taps
1. Set interval to 10 seconds
2. Double-tap 3 times rapidly
3. Wallpaper should change 3 times
4. Then wait - next automatic change should be 10 seconds after last double-tap

### Test 3: Foldable Screen Switch
1. Set interval to 10 seconds
2. Start on inner screen
3. After 5 seconds, close device (switch to outer screen)
4. Timer should continue - 5 seconds later, wallpaper changes on outer screen

### Test 4: Settings While Running
1. Set interval to 30 seconds
2. Wait 10 seconds
3. Change interval to 60 seconds
4. Timer resets - next change happens in 60 seconds, not 20 seconds

## Code Changes Summary

**Files Modified**: `MyWallpaperService.kt`

**Lines Changed**:
- Companion object: Added `sharedUpdateImageRunnable`
- Removed: Instance-level `updateImageRunnable` 
- Added: `executeScheduledUpdate()` method
- Updated: All `removeCallbacks(updateImageRunnable)` → `removeCallbacks(sharedUpdateImageRunnable)`
- Updated: `scheduleNextUpdate()` to use shared runnable
- Updated: `skipToNextWallpaper()` to use shared runnable
- Updated: `settingsPrefsListener` to use shared runnable
- Updated: `albumPrefsListener` to use shared runnable
- Updated: `onSurfaceDestroyed()` to use shared runnable

**No breaking changes** - All existing functionality preserved, just more reliable!
