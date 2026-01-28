# Secret Debug Log Menu

## How to Access
**Tap the toolbar title 5 times rapidly** in the main activity to open the debug log viewer.

## Features

### 1. LogViewerActivity
- **Refresh Button**: Reload logs from logcat
- **Filter Button**: Toggle between:
  - "Filter WallE" - Shows only WallE-tagged logs
  - "Show All" - Shows WallE logs plus warnings/errors from other sources
- **Clear Button**: Clears the entire logcat buffer
- **App Log Button**: Views the persistent app-specific log file

### 2. AppLogger Utility
A custom logging utility that writes to both:
- **Logcat** (for real-time monitoring with `adb logcat`)
- **Persistent file** (`wall_e_debug.log` in cache directory)

#### Usage in Code:
```kotlin
// Initialize (done automatically in MainActivity and MyWallpaperService)
AppLogger.init(context)

// Log messages
AppLogger.d("Debug message")
AppLogger.i("Info message")
AppLogger.w("Warning message")
AppLogger.e("Error message")
AppLogger.e("Error with exception", throwable)
```

### 3. Strategic Logging Points
The following events are now logged to help diagnose issues:

**In MyWallpaperService:**
- Surface created
- Auto-switch success/failure
- Drawable null detection and recovery attempts
- Visibility change recovery

**In MainActivity:**
- App startup

### 4. Log File Management
- **Max size**: 5MB (automatically rotates when exceeded)
- **Location**: App cache directory (cleared on uninstall)
- **Format**: `[MM-dd HH:mm:ss.SSS] LEVEL/TAG: Message`

## Implementation Details

### Files Added:
1. `LogViewerActivity.kt` - Main log viewing activity
2. `LogAdapter.kt` - RecyclerView adapter for log entries
3. `AppLogger.kt` - Persistent logging utility
4. `activity_log_viewer.xml` - Layout for log viewer
5. `item_log.xml` - Layout for individual log entries

### Files Modified:
1. `MainActivity.kt` - Added 5-tap detection and logger initialization
2. `MyWallpaperService.kt` - Added AppLogger calls at key points
3. `AndroidManifest.xml` - Registered LogViewerActivity

### Color Coding in Log Viewer:
- 🔴 **Red (E)**: Errors
- 🟠 **Orange (W)**: Warnings  
- 🔵 **Blue (I)**: Info
- 🟢 **Green (D)**: Debug
- ⚪ **Gray (V)**: Verbose

## Tips for Debugging

1. **Real-time monitoring**: Use `adb logcat WallE:D *:S` to see only WallE logs
2. **Reproduce the issue**: Trigger the black screen or other issue
3. **Open log viewer**: Tap toolbar 5 times
4. **Check timestamps**: Look for what happened right before the issue
5. **Look for patterns**: "drawable is null", "failed to load", "attempting recovery"

## Future Enhancements
- Export logs to file
- Share logs via email/messaging
- Filter by log level
- Search functionality
- Automatic error reporting
