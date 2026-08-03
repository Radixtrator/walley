# Walley

An Android live wallpaper that cycles through your own photos, and can swap albums automatically
based on the time of day or where you are.

Every feature is free. There is no paid tier, no ads, no analytics, and no account.

[![Platform](https://img.shields.io/badge/platform-Android%207.0%2B-3DDC84)](https://developer.android.com)
[![Language](https://img.shields.io/badge/kotlin-2.2-7F52FF)](https://kotlinlang.org)
[![Licence](https://img.shields.io/badge/licence-MIT-blue)](LICENSE)

---

## Features

**Slideshow**
- Set any photos as a rotating live wallpaper, at an interval from seconds to hours
- Sequential or shuffled order — shuffle uses a deck, so nothing repeats until every image has shown
- Double-tap the home screen to skip to the next image
- Optional lock-screen blur with an adjustable strength

**Albums**
- Group photos into albums and choose which ones feed the slideshow
- Add individual images, a multi-selection, or link an entire folder
- Linked folders can be re-scanned on demand to pick up newly added photos

**Automation**
- **Time rules** — activate a given set of albums during a time window, on chosen days
- **Location rules** — activate albums when you arrive at or leave a place, using geofences
- A priority setting decides which wins when a time rule and a location rule overlap

**Other**
- Material You dynamic colours on Android 12+
- Backup and restore everything to a JSON file
- Multi-display aware, so both screens of a foldable stay in sync

## Privacy

Walley does not have a backend. Nothing is uploaded, because there is nowhere to upload it to.

- **Photos** never leave the device. Walley reads them through the Storage Access Framework, which
  grants access to exactly the files and folders you pick — it deliberately does *not* request the
  broad `READ_MEDIA_IMAGES` permission.
- **Location** is optional and only used by location rules. Coordinates are compared against your
  own geofences on-device, and are never stored or transmitted.
- The only network traffic in the app is OpenStreetMap tile fetching in the location picker, and
  it only happens while that screen is open.

## Requirements

| | |
|---|---|
| Min SDK | 24 (Android 7.0) |
| Target SDK | 36 |
| JDK | 17 |
| Kotlin | 2.2.10 |
| AGP / Gradle | 9.0.1 / 9.2.1 |

## Building

```bash
git clone https://github.com/Radixtrator/Wall-E.git
cd Wall-E
./gradlew assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/`. Android Studio users can just open the project —
`local.properties` is generated automatically.

The debug build uses the application ID `com.radixtrator.wall_e.debug`, so it installs alongside a
release build rather than replacing it.

### Release builds

Release builds are signed from a gitignored `keystore.properties`. Without it the build still
succeeds and produces an unsigned APK.

```bash
keytool -genkeypair -v -keystore walley-release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias walley
cp keystore.properties.example keystore.properties   # then fill it in
./gradlew bundleRelease
```

### Checks

```bash
./gradlew lintDebug testDebugUnitTest
```

Lint currently passes with zero errors; please keep it that way.

## Project layout

```
app/src/main/java/com/radixtrator/wall_e/
├── MyWallpaperService.kt      Live wallpaper engine: decoding, drawing, blur, gestures
├── WallpaperScheduler.kt      Slideshow clock (inexact alarms)
├── WallpaperAlarmReceiver.kt  Alarm tick → advance + re-arm
├── WallpaperSwitchWorker.kt   WorkManager backstop if an alarm is dropped
├── GeofenceManager.kt         Registers geofences for location rules
├── TimeRuleWorker.kt          Periodic check for active time rules
├── RulePriorityManager.kt     Arbitrates time rules vs location rules
├── BackupManager.kt           JSON export/import
├── BlurUtils.kt               RenderEffect on API 31+, StackBlur below
├── permissions/               Centralised permission state and request flows
├── data/                      Album, LocationRule, TimeRule models
└── ui/                        Fragments, adapters, ViewModels
```

### How the slideshow clock works

This is the least obvious part of the codebase, and the part most likely to be "fixed" wrongly.

The wallpaper advances from two independent sources:

1. **While the wallpaper is visible**, the engine ticks itself with a `Handler`. This is what makes
   intervals shorter than a minute work, and it costs nothing because the wallpaper is already
   running.
2. **While the screen is off**, `WallpaperScheduler` uses `AlarmManager.setAndAllowWhileIdle`, and
   `WallpaperSwitchWorker` re-fires through WorkManager if an alarm is dropped.

The alarms are *inexact* on purpose. Exact alarms need `SCHEDULE_EXACT_ALARM`, which Google Play
only grants to alarm and calendar apps, and a wallpaper arriving a couple of minutes late is not
worth that. For the same reason there is no foreground service: a slideshow timer does not qualify
for any Play-approved `foregroundServiceType`.

Because two sources can fire for the same slot, `executeScheduledUpdate()` ignores any tick that
arrives within a quarter of the interval of the last one.

### Storage

Albums, rules and settings are stored as JSON in `SharedPreferences` via Gson. This is simple, but
it is the main piece of technical debt in the project; moving to Room would buy type safety and
proper migrations.

### Debug log viewer

Tapping the toolbar five times opens a built-in log viewer. `AppLogger` mirrors everything to
logcat and to a rotating 5 MB file in the app's cache directory, which is what makes it possible
to diagnose wallpaper-engine problems that only show up hours later on a real device.

```bash
adb logcat WallE:D *:S
```

## Contributing

Issues and pull requests are welcome.

A few things worth knowing before you start:

- **Image URIs must be persistable.** Photos are picked with `ActivityResultContracts.OpenDocument`,
  not `GetContent`. Only `ACTION_OPEN_DOCUMENT` returns a URI that survives
  `takePersistableUriPermission`; switching to `GetContent` makes every saved wallpaper fail to
  load after a reboot. This was a real bug — please don't reintroduce it.
- **Never request a permission from a lifecycle callback.** All permission requests go through
  `permissions/`, and must be triggered by an explicit user action. Background location
  additionally needs its disclosure dialog shown *before* the system prompt.
- **Test on a low API level.** `minSdk` is 24, and several past bugs were API-gated calls that only
  crashed on Android 7–9.
- User-facing text belongs in `strings.xml`.

Run `./gradlew lintDebug testDebugUnitTest` before opening a PR.

## Acknowledgements

- [osmdroid](https://github.com/osmdroid/osmdroid) — OpenStreetMap views for the location picker
- [Glide](https://github.com/bumptech/glide) — thumbnail loading
- [Gson](https://github.com/google/gson) — JSON serialisation
- [Material Components for Android](https://github.com/material-components/material-components-android)
- Map data © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors

## Licence

[MIT](LICENSE) © Lucas Plabst
