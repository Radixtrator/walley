# Wall-E Improvement Roadmap

## Code Quality Improvements

### High Priority

- [ ] **Replace RenderScript with Modern Blur**
  - RenderScript is deprecated and will be removed
  - Use RenderEffect (API 31+) for modern devices
  - Implement StackBlur/FastBlur algorithm as fallback for older devices
  - Alternative: Use Glide's built-in blur transformation
  - Location: `MyWallpaperService.kt` → `applyBlurWithRenderScript()`

### Medium Priority

- [ ] **Migrate to Room Database**
  - Currently using SharedPreferences + Gson for data storage
  - Benefits: Type safety, compile-time verification, better performance, migrations
  - Affected: Albums, LocationRules, TimeRules, Settings

- [ ] **Centralize Preference Access**
  - Create a `PreferencesManager` or repository class
  - Currently scattered across multiple files

---

## Features

### Next Up

- [x] **Backup & Restore**
  - Export/import settings, albums, and rules to JSON file
  - Use cases: Device migration, sharing configurations, recovery
  - Implementation: `BackupManager.kt`, `BackupData.kt`
  - Saves to Downloads folder, restores via file picker

---

## Completed

- [x] Fix black screen issues (race condition, URI persistence, bitmap corruption, handler leaks, surface validity)
- [x] Add SCHEDULE_EXACT_ALARM permission for Android 12+
- [x] Add last switch time display
- [x] Double-tap resets timer
- [x] Improve location picker (search, radius input, visual circle overlay)
- [x] Fix XML encoding issues (UTF-8 BOM)
- [x] Time-Based Rules with priority system

---

*Last updated: January 28, 2026*
