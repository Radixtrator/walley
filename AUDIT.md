# Walley audit — 2026-11-30

**Status (2026-12-01):** every item below has been addressed in v1.2.0. Notes in italics mark partial fixes.

This audit was read-only: no code was changed. Paths are relative to `app/src/main/java/com/radixtrator/wall_e/`, except `res/…` paths, which are relative to `app/src/main/`.

Severity: **P0** loses data or crashes · **P1** a visible bug or a broken feature · **P2** polish or robustness.

---

## 1. Bug fixes

### P0: data loss and crashes

- [x] **The cleanup worker permanently deletes photos after a temporary read failure.**
  - `AlbumCleanupWorker.kt:75-92`: `isImageValid` returns false for *any* exception, for example when the SD card is unmounted or a cloud provider is offline, and the URIs are then removed for good.
  - Fix: remove an image only on `SecurityException` or `FileNotFoundException`, and only after N consecutive failures.
- [x] **Album writes from different places overwrite each other.**
  - `ui/AlbumViewModel.kt` caches the album list once in `init` and writes its whole copy back on every change.
  - `GeofenceBroadcastReceiver.kt:96`, `TimeRuleWorker.kt:113` and `AlbumCleanupWorker.kt:62` all write the same `albums` key with no lock.
  - As a result, renaming an album can undo what a rule just switched, or bring back images the cleanup worker removed.
  - Fix: route every read and write through a single synchronized `AlbumRepository`, and have the ViewModel observe changes to the prefs.
- [x] **Restoring the wrong JSON file wipes everything.**
  - `BackupManager.kt:84-103`: every field of `BackupData` has a default, so `{}` is accepted as a valid backup. Restore is also non-atomic, and `"albums": null` writes the literal string `"null"`.
  - Fix: validate the version, the required fields and that nothing is null *before* writing anything, then commit everything in one step.
- [x] **The screens are not refreshed after a restore.**
  - `ui/SettingsFragment.kt:339-355`: the ViewModels keep their pre-restore lists. Geofences are re-registered for the old rules, and the next edit writes the old data back.
  - Fix: add `reload()` to all three ViewModels, call it after restore, then re-run the geofence and time-rule setup.
- [x] **Gson skips Kotlin default values.**
  - In `data/Album.kt`, `data/LocationRule.kt` and `data/TimeRule.kt`, fields missing from older JSON load as `0`, `false` or `null`.
  - With `radiusMeters=0`, `Geofence.Builder` throws inside `BootReceiver`, which crashes it. A `daysOfWeek` of `null` makes `isActiveNow` throw a null-pointer exception, and `isEnabled=false` silently disables the rules.
  - Fix: give every field a default, or normalise the values after parsing. Wrap the `fromJson` calls in try/catch.
- [x] **Large photos run out of memory.**
  - `MyWallpaperService.kt:943-1014`: the code calls `readBytes()` on the whole file, and the `inSampleSize` loop stops while the image is still larger than the target, so a 12 MP photo is decoded at full size.
  - `BlurUtils.kt:124,190` then scales the blurred copy back up to the source size.
  - Fix: use `ImageDecoder` with `setTargetSize` on API 28+, or decode from the stream down to the crop size. Blur at surface size.
- [x] **A bitmap is freed on the decode thread while the main thread may draw it.** At `MyWallpaperService.kt:976-981`, the OOM handler recycles `cachedBlurredBitmap` off the main thread. Fix: post the release to `handler`.

### P1: features that misbehave

- [x] **Recycled rows toggle the wrong item.**
  - `ui/AlbumAdapter.kt:43/80`, `ui/TimeRuleAdapter.kt:58`, `ui/LocationRuleAdapter.kt:65`: `isChecked` is set *before* the listener is replaced, so the previous item's listener fires and flips the wrong album or rule.
  - Fix: call `setOnCheckedChangeListener(null)`, then set `isChecked`, then attach the new listener.
- [x] **When no image loads, the slideshow keeps retrying a full scan on the main thread.**
  - `MyWallpaperService.kt:302-352, 376-434`: the deadline is never moved forward, so every 1–10 s the main thread opens every URI.
  - Fix: always call `scheduleNext`, back off between retries, and decode on the background executor.
- [x] **Overnight time rules use the wrong day.**
  - `data/TimeRule.kt:79`: a Friday 22:00–06:00 rule is off at 02:00 on Saturday, and a Saturday-only rule wrongly turns on then.
  - Fix: for the part after midnight, check the *previous* day.
- [x] **A time rule whose start equals its end never fires.** *(Now means "All day".)* This is in `data/TimeRule.kt:86` and `ui/AddTimeRuleDialogFragment.kt:187`. Fix: reject equal times in the dialog, or treat them as "all day".
- [x] **Location rules don't work with "Approximate" location.**
  - `permissions/PermissionsManager.kt:94-96` accepts COARSE, but geofencing needs FINE. The banner hides while the geofences silently fail.
  - Fix: require FINE location, and ask the user to upgrade to precise.
- [x] **Rule priority only works one way.**
  - `GeofenceBroadcastReceiver.kt:57-65` never checks priority.
  - Exit-triggered rules are never marked active.
  - The "active" state expires after 30 minutes even while the user is still inside the geofence.
- [x] **Every geofence re-fires ENTER when they are re-registered.**
  - `GeofenceManager.kt:57`: `INITIAL_TRIGGER_ENTER` runs again whenever any rule is edited.
  - Fix: add or remove only the geofence that changed.
- [x] **The first image is skipped as soon as the wallpaper becomes visible.** At `MyWallpaperService.kt:463-527`, `last_switch_time` isn't written on reload or on the first load, so `catchUpIfOverdue` moves on at once. Fix: write it in `startTransition`.
- [x] **Camera photos can appear rotated.** EXIF orientation is ignored at `MyWallpaperService.kt:965`; `ImageDecoder` or `ExifInterface` would fix it. *(Fixed on Android 9+ by the ImageDecoder change; Android 7–8 still need `ExifInterface`.)* *(Android 7–8 now read EXIF with ExifInterface; 9+ via ImageDecoder.)*
- [x] **Rescanning a folder deletes images that were added one by one.** At `ui/AlbumDetailFragment.kt:616`, the rescan replaces the whole list. Fix: replace only the URIs that belong to the folder tree.
- [x] **Linking a folder adds duplicates.** *(Duplicates fixed via `distinct()`; the old folder's images still stay.)* In `ui/AlbumDetailFragment.kt:428,566`, `addImagesToAlbum` doesn't deduplicate, and when a different folder is linked the old folder's images stay. *(Linking a new folder now replaces the old folder's images.)*
- [x] **Persisted URI grants are never released.** No code calls `releasePersistableUriPermission`, and Android caps an app at 512 grants (128 before Android 11). Release the grant when an image, an album or a linked folder is removed.
- [x] **Restored URIs have no permission on a new device.** *(Albums are flagged "needs access", with a Reconnect folder button.)* `AlbumCleanupWorker` then strips them all. After a restore, compare the URIs against `persistedUriPermissions` and ask the user to re-link folders instead of deleting.
- [x] **The album detail screen disappears after rotation.**
  - `MainActivity.kt:105-140`: container visibility is set by hand and never restored, so the restored fragment sits in a container that is `gone`.
  - Fix: derive visibility from `backStackEntryCount`.
- [x] **The Save button is disabled when editing a location rule.** At `ui/AddLocationRuleDialogFragment.kt:168`, call `updateAddButtonState()` at the end of `onShow` and in the albums observer.
- [x] **The rule dialogs lose their times, selected albums and picked location on rotation.** This affects `AddTimeRuleDialogFragment.kt` and `AddLocationRuleDialogFragment.kt`.
- [x] **Coordinates are always labelled "N, W".** At `ui/LocationRuleAdapter.kt:62`, Berlin shows as "13.4° W". Choose N/S and E/W from the sign.
- [x] **The "Set wallpaper" banner can crash.** At `ui/SettingsFragment.kt:103-110`, `startActivity` has no try/catch, unlike onboarding. Move it into one shared helper with a fallback.
- [x] **Onboarding and the log viewer draw under the system bars.** *(About fixed too.)*
  - Android 15+ forces edge-to-edge at targetSdk 36. Add `enableEdgeToEdge()` and insets handling, as `MapActivity` does.
- [x] **The settings menu stays on top of the album detail screen.** At `SettingsFragment.kt:280`, the menu provider is tied to RESUMED, and pager fragments stay resumed. The detail screen also has no title and no Up arrow.

### P2: robustness and performance

- [x] Folder scan, rescan and backup I/O all run on the main thread, which can cause an ANR on large folders or cloud folders. Move them to `Dispatchers.IO` and show a progress indicator (`AlbumDetailFragment.kt:536-622`, `SettingsFragment.kt:322,339`). *(Folder scan and rescan fixed; backup and restore file I/O still on the main thread.)*
- [x] The engine decodes on the main thread in several places (`MyWallpaperService.kt:393, 405, 511, 602, 821, 1100-1123`), and the screen-state receiver holds the `engines` lock while it decodes.
- [x] Preload problems in `MyWallpaperService.kt:648-700, 1404`:
  - It can reorder or skip images.
  - It can leave a bitmap stranded in an engine that has been destroyed.
  - After a reshuffle, the image just shown can come up again immediately.
- [x] If two engines are visible at once (preview and home), both advance the slideshow and keep separate shuffle decks (`MyWallpaperService.kt:302-352`).
- [x] `WallpaperScheduler.kt:83,113` re-enqueues WorkManager with `REPLACE` on every tick, which means a database write every 5 s at short intervals.
- [x] `AppLogger.kt:59-87` has two problems:
  - The log only rotates in `init`, so it grows without limit in the long-lived wallpaper process.
  - It writes to disk synchronously on the main thread and logs image URIs.
- [x] `BlurUtils.kt` has three problems:
  - The StackBlur fallback (API ≤30) is mathematically wrong and runs in place, which causes streaks.
  - `HardwareRenderer` and `ImageReader` leak when an exception is thrown.
  - The blur is rebuilt on every screen on/off.
- [x] Deleting an album leaves its ID in rules, and a rule whose albums are all gone empties the slideshow (`ui/AlbumViewModel.kt:98`).
- [x] Geofence edge cases:
  - Geofences are not re-registered when location is turned back on, or after an app update (`MY_PACKAGE_REPLACED`).
  - More than 100 rules makes the whole `addGeofences` call fail.
  - `setLoiteringDelay` does nothing without DWELL.
  - `BootReceiver` doesn't use `goAsync()`.
- [x] MapActivity:
  - Its permission request bypasses `LocationPermissionFlow`.
  - It doesn't call `disableMyLocation()` in `onPause`.
  - It defaults to (0,0).
  - It allows a 10 m radius, but geofences need about 100 m to work reliably.
- [x] `TimeRuleScheduler.kt:47` makes a non-unique immediate check.
- [x] The interval field silently saves 0 or an empty value on every keystroke (`SettingsFragment.kt:369`).
- [x] Album names can be empty (`AddAlbumDialogFragment.kt:24`).
- [x] Clear logs has no confirmation (`LogViewerActivity.kt:34`).
- [x] Stale comments mention a Foreground Service and `scheduleAtFixedRate` that are gone (`MyWallpaperService.kt:45, 436`), and `sharedHandler` is unused.

---

## 2. Usability and UX

- [x] *(Undo Snackbar for images, rules and albums; images also have "Don't ask again for 24 hours".)* **Rules are deleted without confirmation or undo** (`SettingsFragment.kt:163,188`). Use an optimistic delete with an "Undo" Snackbar for rules, images and albums.
- [x] **The onboarding copy over-promises.**
  - `res/values/strings.xml:17` says Walley "keeps it in sync as you add new pictures", but folders only refresh when the user taps Refresh.
  - Fix: either add a periodic rescan worker or change the copy.
- [x] **Settings is one long, flat page** (`fragment_settings.xml`, 500 lines). Fix:
  - Group it under headers: *Slideshow* · *Gestures & lock screen* · *Automation*.
  - Move rules to their own **Rules** tab, with an empty state and a FAB. Today the FAB adds a rule into a collapsed section, so the new rule is invisible.
- [x] **The interval, the most important setting, is a bare EditText and Spinner.** Replace it with preset chips (`15 min · 1 h · 6 h · Custom`) or an exposed dropdown menu with validation.
- [x] **Hidden gestures.**
  - Renaming an album means tapping its title, and nothing shows that the title is tappable. Add a pencil icon or a "Rename" menu item.
  - Double-tap-to-skip has no explanation. Add supporting text to the switch.
  - The debug logs open after a secret 5-tap gesture. Remove it, since About already links to them.
- [x] **Toasts are used for feedback.** Use Snackbars for backup, restore, import and refresh results. After a backup, add an "Open" action.
- [x] **No loading state while a folder is imported or refreshed.**
- [x] **12-hour clock only** (`AddTimeRuleDialogFragment.kt:96-164`). Use `DateFormat.is24HourFormat` or `MaterialTimePicker`.
- [x] **The collapsed or expanded state of the rules section is lost on recreation** (`SettingsFragment.kt:284`).
- [x] **The current-wallpaper card shows the URI's `lastPathSegment`,** which is an encoded document ID, not a file name.
- [x] **Wording.** One toast says "'Entire Folder'" but the menu item reads "Entire folder" (`AlbumDetailFragment.kt:269`). Counts are built by hand ("1 images"). Use `<plurals>` and `DateUtils.getRelativeTimeSpanString`. *(Plurals and relative times done in the screens touched so far.)*

### Accessibility

- [x] Some touch targets are smaller than 48dp:
  - the image delete button (32dp, `item_image.xml:23`)
  - the album delete button (40dp)
  - the map radius buttons (44dp)
- [x] Missing `contentDescription`:
  - The album FAB has none.
  - Every grid image is read as "Album image".
  - The Edit and Delete buttons don't name their rule.
  - Decorative icons should be set to `importantForAccessibility="no"`.
- [x] Text at 11sp in settings and the log list. Use M3 text appearances (12sp minimum).
- [x] The amber banner (`#F57C00` on `#FFB74D`) has a contrast ratio of about 1.5:1, which fails WCAG.

---

## 3. Visual polish ("make it pretty")

- [x] **Move fully to Material 3.** The app uses an M3 theme but MDC2 widgets:
  - Replace `Widget.MaterialComponents.*` buttons, `SwitchMaterial`, `androidx.cardview.CardView` and `AlertDialog.Builder` with `Widget.Material3.*`, `MaterialSwitch`, `MaterialCardView` and `MaterialAlertDialogBuilder`.
- [x] **Remove hardcoded colors so dark mode and Material You work.**
  - The amber banner in `fragment_settings.xml:28-72` should use `colorTertiaryContainer` and `colorOnTertiaryContainer`.
  - `holo_red_dark` in `item_time_rule.xml:120` should use `?attr/colorError`.
  - The `Color.WHITE` fallback in `LogAdapter.kt:34-39` is invisible in light mode.
  - The white delete "X" with no scrim in `item_image.xml:31` is invisible on light photos.
- [x] **Replace the `@android:drawable/ic_menu_*` icons** with outlined Material Symbols vectors tinted `?attr/colorOnSurfaceVariant`.
- [x] **Define design tokens.** Today: *(Partly: spacing dimens and filled cards added; theme-wide shape tokens not set.)*
  - Corner radii vary (8, 12, 16, 24 and 28dp).
  - Elevations vary (2, 4, 6 and 12dp).
  - `dimens.xml` has one unused value.
  - Fix: add `spacing_s/m/l` (8, 16, 24), set `shapeAppearanceCornerMedium/Large` in the theme, and use `CardView.Filled` for lists and `.Elevated` only for the hero card.
- [x] **Use a type scale.** Replace the hand-set 24, 20, 18 and 14sp sizes with `?attr/textAppearanceHeadlineSmall`, `TitleMedium`, `BodyMedium` and `LabelLarge`.
- [x] **Flatten the rule cards.**
  - Today there are cards inside a card, with a 48dp indent and Edit and Delete text buttons.
  - Replace them with M3 list rows: a leading icon, a headline and a supporting line, and a trailing `MaterialSwitch`. Tap a row to edit it; delete from the overflow menu or by swiping.
- [x] **Improve the image grid.** *(Adaptive square tiles and a readable remove button; multi-select still to do.)*
  - Today it is a fixed 3 columns of 120dp-high tiles, which stretch on tablets.
  - Fix: use a responsive span (`widthDp / 120`) and square `ShapeableImageView` tiles with 12dp corners and 2dp gutters.
  - Replace the per-tile "X" with long-press multi-select and a contextual "Delete N" action.
- [x] **Albums list.**
  - Show thumbnails in a rounded `ShapeableImageView`.
  - The "include in slideshow" checkbox reads like "select"; a `MaterialSwitch` or a tonal "In slideshow" chip would be clearer.
  - The placeholder is `ic_launcher_background`, a flat grey square; use `ic_empty_albums` on `colorSurfaceVariant`.
  - On tablets, use a 2-column grid of cover cards.
- [x] **Turn the current-wallpaper card into the hero.** Show a full-width 16:9 preview with 16dp corners, with tonal **Next** and **Open album** buttons beneath it. *(Done, without the "Next" button: the wallpaper isn't on screen while the app is open, so it couldn't show the change.)*
- [x] **Onboarding.**
  - Replace the hand-built dots with animated pill indicators.
  - Use `HeadlineMedium` for titles.
  - Make the CTA a full-width M3 button.
- [x] **About page.** Turn the contact rows into M3 list items with chevrons.
- [x] **Launcher icon.**
  - Only `mipmap-anydpi-v26` exists, so API 24–25 have no icon. Add a default mipmap.
  - Add a dedicated single-path `<monochrome>` layer for themed icons.
- [x] **Move strings to resources.** Most UI text is hardcoded in layouts and Kotlin. Moving it to `strings.xml` is a prerequisite for consistent copy and for translation.

---

## Suggested order

1. **P0 data safety:** the cleanup worker, an album repository with a lock, restore validation and reload, Gson defaults, decode sizing.
2. **Quick P1 wins:** the adapter listener order, the N/W label, the Save button, the overnight day check, the insets, the banner try/catch.
3. **UX:** undo on delete, a Rules tab, interval chips, Snackbars.
4. **Visual pass:** M3 widgets, tokens, icons, the grid and the hero card.
