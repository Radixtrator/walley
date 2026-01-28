# Black Screen Fix - Canvas Lock Issue

## Problem Identified

User reported: "the black screen is not just when a switch happened. if i then go to an app and back home the wallpaper is fixed"

### Root Cause
The black screen was caused by **two separate issues**:

1. **Visibility Check**: The original code checked `if (isVisible)` before drawing during transitions. When the wallpaper switched while the home screen wasn't visible (screen off, app in foreground, etc.), it would skip drawing entirely, resulting in a black screen.

2. **Canvas Lock Failure**: `lockCanvas()` can return `null` when the surface isn't ready. The code would silently skip drawing in this case, leaving a black screen. When the user switched to an app and back, `onVisibilityChanged(true)` would trigger a redraw with the surface now ready, fixing the display.

## Solutions Implemented

### 1. Remove Visibility Check in Transitions
**File**: `MyWallpaperService.kt` - `startTransition()`

**Before**:
```kotlin
handler.postDelayed({
    if (isVisible) {
        drawFrame()
    } else {
        Log.d("WallE", "Wallpaper not visible, skipping draw")
    }
}, 50)
```

**After**:
```kotlin
handler.postDelayed({
    // Always draw during transition, regardless of visibility
    Log.d("WallE", "Drawing new wallpaper (isVisible=$isVisible)")
    AppLogger.i("Drawing transition - isVisible=$isVisible")
    drawFrame()
}, 100) // Increased delay to 100ms for more stability
```

**Rationale**: The wallpaper should be drawn even if not currently visible, so it's ready when visibility changes.

### 2. Canvas Lock Retry Logic
**File**: `MyWallpaperService.kt` - `drawFrame()`

**Added**:
- `drawRetryCount` variable to track attempts
- `maxDrawRetries = 5` constant
- Retry logic when `lockCanvas()` returns null

**Implementation**:
```kotlin
} finally {
    if (canvas != null) {
        holder.unlockCanvasAndPost(canvas)
    } else {
        // Canvas lock failed - surface not ready
        drawRetryCount++
        if (drawRetryCount <= maxDrawRetries) {
            Log.w("WallE", "lockCanvas() returned null (attempt $drawRetryCount/$maxDrawRetries) - retrying")
            AppLogger.w("Failed to lock canvas (attempt $drawRetryCount/$maxDrawRetries) - retrying in 200ms")
            handler.postDelayed({ drawFrame() }, 200)
        } else {
            Log.e("WallE", "Failed to lock canvas after $maxDrawRetries attempts - giving up")
            AppLogger.e("Failed to lock canvas after $maxDrawRetries attempts")
            drawRetryCount = 0
        }
    }
}
```

**Rationale**: When the surface isn't ready, retry drawing after a short delay instead of giving up. This handles cases where the surface is temporarily unavailable during wallpaper switches.

### 3. Enhanced Logging
Added comprehensive logging to track:
- Visibility state during transitions
- Canvas lock success/failure
- Retry attempts and outcomes
- Final success or failure after max retries

This allows debugging via the secret log menu (tap toolbar 5 times).

## Expected Behavior

### Before Fix:
1. Wallpaper auto-switches at scheduled interval
2. If surface not ready or visibility false → black screen
3. User opens app and returns home → `onVisibilityChanged` fires
4. Redraw succeeds → wallpaper appears

### After Fix:
1. Wallpaper auto-switches at scheduled interval
2. Always attempts to draw (ignores visibility)
3. If surface not ready → retries up to 5 times with 200ms delays
4. Wallpaper should appear correctly even if initially not visible
5. No black screen under normal conditions

## Testing Checklist

- [x] Automatic wallpaper switch while screen is on
- [ ] Automatic switch while screen is off/locked
- [ ] Automatic switch while in another app
- [ ] Switch to app and back to home after wallpaper change
- [ ] Multiple rapid switches
- [ ] Check debug logs for canvas lock failures

## Related Files Modified

1. `MyWallpaperService.kt`:
   - Added `drawRetryCount` and `maxDrawRetries` variables
   - Modified `startTransition()` to always draw
   - Enhanced `drawFrame()` with retry logic
   - Added extensive logging

## Debug Commands

View logs after issue occurs:
1. Tap toolbar 5 times to open log viewer
2. Look for:
   - "Drawing transition - isVisible=false" (visibility issue)
   - "Failed to lock canvas" (surface not ready)
   - "attempt X/5" (retry attempts)
