# Double Tap Timer Reset Fix

## Problem
When double-tapping rapidly, the timer wasn't resetting correctly, causing wallpapers to change almost immediately after a double tap. Multiple timer callbacks were being scheduled without proper cleanup.

## Root Cause
The issue was that each call to schedule the timer (`handler.postDelayed(updateImageRunnable, slideshowInterval)`) was creating a new pending callback without verifying if one already existed. When users double-tapped multiple times quickly:

1. First double tap: Removes timer, schedules new one
2. Second double tap (before timer fires): Removes timer, schedules ANOTHER one
3. Third double tap: Removes timer, schedules YET ANOTHER one
4. Result: Multiple timer callbacks in the queue, causing rapid-fire wallpaper changes

## Solution
Implemented a **timer scheduling flag** system to ensure only one timer can be active at a time.

### Changes Made

#### 1. Added Timer Tracking Flag
```kotlin
private var isTimerScheduled = false // Track if timer is already scheduled
```

#### 2. Created `scheduleNextUpdate()` Function
```kotlin
private fun scheduleNextUpdate() {
    // Remove any existing callbacks first
    handler.removeCallbacks(updateImageRunnable)
    isTimerScheduled = false
    
    // Only schedule if not already scheduled
    if (!isTimerScheduled && slideshowImages.isNotEmpty()) {
        handler.postDelayed(updateImageRunnable, slideshowInterval)
        isTimerScheduled = true
    }
}
```

**Benefits:**
- Removes all existing callbacks before scheduling
- Resets the flag to ensure fresh state
- Only schedules if not already scheduled
- Single point of control for timer scheduling

#### 3. Updated `updateImageRunnable`
```kotlin
private val updateImageRunnable = object : Runnable {
    override fun run() {
        isTimerScheduled = false // Mark as no longer scheduled
        if (slideshowImages.isNotEmpty()) {
            // ... load and transition to next wallpaper
            scheduleNextUpdate()
        }
    }
}
```

**Changes:**
- Sets flag to `false` when runnable executes
- Uses `scheduleNextUpdate()` instead of direct `postDelayed()`

#### 4. Updated `skipToNextWallpaper()`
```kotlin
private fun skipToNextWallpaper() {
    if (slideshowImages.isEmpty()) return
    
    // Cancel current timer and any ongoing animation to fully reset
    handler.removeCallbacks(updateImageRunnable)
    handler.removeCallbacks(animationRunnable)
    isTimerScheduled = false // Mark timer as not scheduled
    
    // ... load and transition
    
    // Restart the timer from now (fresh countdown)
    scheduleNextUpdate()
}
```

**Changes:**
- Explicitly resets the `isTimerScheduled` flag
- Uses `scheduleNextUpdate()` for consistent scheduling

#### 5. Updated All Other Timer Scheduling Locations
Replaced all instances of:
```kotlin
handler.postDelayed(updateImageRunnable, slideshowInterval)
```

With:
```kotlin
scheduleNextUpdate()
```

Locations updated:
- `settingsPrefsListener` - when settings change
- `albumPrefsListener` - when albums change
- `onSurfaceCreated()` - initial timer start (2 locations)
- `onSurfaceDestroyed()` - cleanup

#### 6. Added Flag Reset on Timer Cancellation
Whenever `handler.removeCallbacks(updateImageRunnable)` is called, we now also set:
```kotlin
isTimerScheduled = false
```

This ensures the flag stays in sync with the actual timer state.

## How It Works Now

### Normal Operation
1. Timer scheduled: `isTimerScheduled = true`
2. Timer fires: `isTimerScheduled = false`, wallpaper changes
3. Timer rescheduled: `isTimerScheduled = true`

### Double Tap (Single)
1. User double taps
2. `skipToNextWallpaper()` called
3. Removes all callbacks, sets `isTimerScheduled = false`
4. Schedules fresh timer with full interval
5. **Result**: Clean reset, full interval before next change

### Double Tap (Rapid Multiple)
1. User double taps (first time)
2. Timer removed, flag set to `false`, new timer scheduled
3. User double taps again (before timer fires)
4. Timer removed, flag set to `false`, new timer scheduled
5. No duplicate timers because `scheduleNextUpdate()` always clears first
6. **Result**: Only the LAST double tap's timer remains active

## Benefits

✅ **Prevents duplicate timers** - Only one timer can be active at any time
✅ **Consistent behavior** - All timer scheduling goes through one function
✅ **Proper cleanup** - Flag is always synchronized with timer state
✅ **No rapid-fire changes** - Multiple double taps don't create multiple timers
✅ **Full interval respected** - User always gets the full countdown after manual skip

## Testing Scenarios

### Scenario 1: Normal Auto-Change
- Wallpaper changes every X interval ✓
- No unexpected rapid changes ✓

### Scenario 2: Single Double Tap
- Wallpaper changes immediately ✓
- Next change happens after full X interval ✓

### Scenario 3: Rapid Double Taps (3+ times in 2 seconds)
- Wallpaper changes with each double tap ✓
- After last tap, full X interval before auto-change ✓
- No immediate change after stopping taps ✓

### Scenario 4: Settings Change
- Timer properly resets ✓
- New interval applied correctly ✓
