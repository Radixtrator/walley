# Random Order & Double Tap Improvements

## Issues Fixed

### 1. **Random Order Shuffle Deck**
**Problem**: Random order wasn't working correctly - images were being shuffled in the source list instead of using a proper shuffle deck approach.

**Solution**:
- Removed pre-shuffling of `slideshowImages` list
- The shuffle deck (`shuffledQueue`) is now the only source of randomization
- When `randomOrder` is enabled:
  - `shuffledQueue` starts empty
  - On first call to `getNextImage()`, fills with all images and shuffles
  - Returns one image at a time from the shuffled queue
  - When empty, automatically reshuffles and refills
  - Ensures all images are shown once before any repeats

### 2. **Timer Reset on Double Tap**
**Problem**: Timer wasn't fully resetting when user double-tapped.

**Solution**:
- Added removal of both `updateImageRunnable` AND `animationRunnable` callbacks
- Ensures complete cleanup before starting new timer
- Fresh countdown starts from the moment of double tap
- No overlap or race conditions with existing timers

### 3. **Double Tap Toggle Setting**
**Problem**: No way to disable double tap if users accidentally trigger it.

**Solution**:
- Added `double_tap_switch` to settings UI
- Added `doubleTapEnabled` preference (default: true)
- Double tap handler checks setting before responding
- Saves/loads from SharedPreferences
- Updates in real-time when setting changes

## Code Changes

### MyWallpaperService.kt

#### New Property
```kotlin
private var doubleTapEnabled = true
```

#### Updated loadSettings()
```kotlin
doubleTapEnabled = sharedPreferences.getBoolean("double_tap_enabled", true)
```

#### Updated onTouchEvent()
```kotlin
override fun onTouchEvent(event: MotionEvent): Boolean {
    // Check if double tap is enabled
    if (!doubleTapEnabled) {
        return super.onTouchEvent(event)
    }
    // ... rest of double tap logic
}
```

#### Updated skipToNextWallpaper()
```kotlin
// Cancel current timer and any ongoing animation to fully reset
handler.removeCallbacks(updateImageRunnable)
handler.removeCallbacks(animationRunnable)
```

#### Fixed loadSlideshowImages()
```kotlin
// Don't shuffle here - let the shuffle deck handle it in getNextImage
// Reset shuffle queue to force reshuffle
if (randomOrder) {
    shuffledQueue.clear()
}
```

#### Settings Listener Update
```kotlin
when (key) {
    "interval_value", "interval_unit", "random_order", "double_tap_enabled" -> {
        // ... reload settings
    }
}
```

### SettingsFragment.kt

#### Added Switch Listener
```kotlin
binding.doubleTapSwitch.setOnCheckedChangeListener { _, _ -> saveSettings() }
```

#### Updated saveSettings()
```kotlin
val doubleTapEnabled = binding.doubleTapSwitch.isChecked
// ...
putBoolean("double_tap_enabled", doubleTapEnabled)
```

#### Updated loadSettings()
```kotlin
val doubleTapEnabled = sharedPreferences.getBoolean("double_tap_enabled", true)
binding.doubleTapSwitch.isChecked = doubleTapEnabled
```

### fragment_settings.xml

#### Added Switch
```xml
<com.google.android.material.switchmaterial.SwitchMaterial
    android:id="@+id/double_tap_switch"
    android:layout_width="0dp"
    android:layout_height="wrap_content"
    android:text="Enable Double Tap to Skip"
    android:checked="true"
    ... />
```

## How It Works Now

### Random Order (Shuffle Deck)
1. User enables "Random Order"
2. `shuffledQueue` starts empty
3. First image request:
   - Fills queue with all images
   - Shuffles the queue
   - Returns first image
4. Subsequent requests:
   - Returns next image from queue
   - When queue is empty, reshuffles ALL images again
5. **Result**: No duplicates until all images have been shown

### Double Tap
1. User double-taps the wallpaper (if enabled)
2. **All timers and animations are cancelled**
3. Next image loads with transition
4. **Fresh timer starts** - full interval before next auto-change
5. If disabled in settings, double tap does nothing

## Benefits
- ✅ True shuffle deck - no repeats until all images shown
- ✅ Clean timer reset on manual skip
- ✅ User control over double tap feature
- ✅ Real-time settings updates
- ✅ Better randomization experience
