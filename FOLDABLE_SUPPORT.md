# Foldable Device Support

## Overview
This wallpaper app supports both standard and foldable devices with dual-screen synchronization.

## How It Works

### Single-Screen Devices (Standard Phones/Tablets)
- **One wallpaper engine** is created
- **Shared state** is used but only by the single engine
- **No synchronization overhead** - the sync function returns early when only one engine exists
- **Behavior**: Works exactly as expected with no performance impact

### Dual-Screen Devices (Foldables)
- **Two wallpaper engines** are created (one per screen)
- **Shared state** keeps both screens synchronized
- **Automatic sync**: When wallpaper changes on one screen, both screens update simultaneously
- **Synchronized animations**: Fade transitions happen at the same time on both displays
- **Double-tap support**: Tapping either screen skips wallpaper on both screens

## Implementation Details

### Shared State Variables
- `sharedCurrentImageUri`: Current wallpaper URI
- `sharedPreviousImageUri`: Previous wallpaper URI (for transitions)
- `sharedIsAnimating`: Animation state
- `sharedAnimationStartTime`: Animation timing
- `engines`: List of active wallpaper engines

### Key Functions
- `syncTransitionToOtherEngines()`: Updates all other screens (skips if single screen)
- `syncFromSharedState()`: Receives sync updates from other screens
- Engine registration/unregistration in `onSurfaceCreated/Destroyed`

## Performance
- **Single screen**: No overhead, early return from sync function
- **Dual screen**: Minimal overhead, only syncs drawable references and timestamps
- **Thread-safe**: All engine list operations are synchronized

## Testing
- ✅ Single screen device: Normal operation
- ✅ Foldable (folded): Shows on outer screen
- ✅ Foldable (unfolded): Shows same wallpaper on both screens
- ✅ Foldable (transition): Smooth sync when folding/unfolding
