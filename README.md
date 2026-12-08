<div align="center">

<img src="docs/images/icon.png" width="112" alt="Walley icon">

# Walley

**Your own photos as a live wallpaper that changes with the time and the place.**

Free and open source. No ads, no tracking, no account.

[![Get it on Obtainium](https://img.shields.io/badge/Obtainium-Get%20it-7C4DFF?style=for-the-badge)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.radixtrator.wall_e%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FRadixtrator%2Fwalley%22%2C%22author%22%3A%22Radixtrator%22%2C%22name%22%3A%22Walley%22%7D)
[![Latest release](https://img.shields.io/github/v/release/Radixtrator/walley?style=for-the-badge&label=APK)](https://github.com/Radixtrator/walley/releases/latest)
[![Support on Ko-fi](https://img.shields.io/badge/Ko--fi-Support-FF5E5B?style=for-the-badge&logo=kofi&logoColor=white)](https://ko-fi.com/radixtrator)

[![Platform](https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Licence](https://img.shields.io/badge/licence-MIT-blue)](LICENSE)

<img src="docs/images/hero.jpg" alt="Walley screens: slideshow settings, the live wallpaper on the home screen, albums, and rules" width="100%">

</div>

## Features

- **Your photos as a live wallpaper**, changing anywhere from every few seconds to every few hours
- **Shuffle that doesn't repeat** a photo until every one has been shown
- **Double-tap the home screen** to skip to the next photo
- **Albums**: group photos, or link a whole folder and pick up new pictures with one tap
- **Time rules**: show different albums in the morning, at night or on weekends
- **Location rules**: show a different album at home, at work or anywhere else you choose
- **Lock screen blur** with adjustable strength
- **Completely free and private**: no ads, no tracking, no account, and your photos never leave your phone

## Screenshots

<table>
  <tr>
    <td align="center"><img src="docs/images/screenshot-settings.jpg" width="200" alt="Settings: current wallpaper, interval and shuffle"><br><sub>Slideshow settings</sub></td>
    <td align="center"><img src="docs/images/screenshot-albums.jpg" width="200" alt="Albums list"><br><sub>Albums</sub></td>
    <td align="center"><img src="docs/images/screenshot-album.jpg" width="200" alt="A linked folder album"><br><sub>A linked folder</sub></td>
    <td align="center"><img src="docs/images/screenshot-rules.jpg" width="200" alt="Time and location rules"><br><sub>Time and location rules</sub></td>
  </tr>
</table>

<details>
<summary><b>Full feature list</b></summary>

**Slideshow**
- Set any photos as a rotating live wallpaper, at an interval from seconds to hours
- Sequential or shuffled order. Shuffle uses a deck, so nothing repeats until every image has shown
- Double-tap the home screen to skip to the next image
- Optional lock-screen blur with an adjustable strength

**Albums**
- Group photos into albums and choose which ones feed the slideshow
- Add individual images, a multi-selection, or link an entire folder
- Linked folders can be re-scanned on demand to pick up newly added photos

**Automation**
- **Time rules**: activate a given set of albums during a time window, on chosen days
- **Location rules**: activate albums when you arrive at or leave a place, using geofences
- A priority setting decides which wins when a time rule and a location rule overlap

**Other**
- Material You dynamic colours on Android 12+
- Backup and restore everything to a JSON file, with optional automatic backup to a folder
- Multi-display aware, so both screens of a foldable stay in sync

</details>

## Install

- **Obtainium (recommended):** tap the badge on your phone. Obtainium adds Walley and installs
  every new release automatically. Or add `https://github.com/Radixtrator/walley` in Obtainium by hand.
- **Manually:** download the `walley-x.y.z.apk` asset from the
  [latest release](https://github.com/Radixtrator/walley/releases/latest).

Every release is signed with the same key, so updates install over the previous version.

### Keeping your setup across reinstalls

Settings → **Backup & restore** saves your albums, rules and settings to a file. Turn on
**Automatic backup** and pick a folder (one that survives an uninstall, like Documents or a synced
cloud folder) and Walley keeps that file up to date. After reinstalling, open the Albums tab and tap
**Restore from backup**. Android doesn't let a reinstalled app keep access to photos, so open each
album afterwards and tap **Reconnect folder** (or add the photos again).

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
git clone https://github.com/Radixtrator/walley.git
cd walley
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
./gradlew assembleRelease
```

### Releases (GitHub Actions)

`.github/workflows/ci.yml` runs tests, lint and a debug build on every push to `main` and every
pull request. `.github/workflows/release.yml` publishes a signed APK whenever a `vX.Y.Z` tag is
pushed, after checking that the tag matches `versionName` and `versionCode` in
`app/build.gradle.kts` (version code `X*10000 + Y*100 + Z`). F-Droid builds from source and reads the
version from that file too, so it has to be bumped there before tagging.

One-time setup: add these repository secrets (Settings → Secrets and variables → Actions):

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | `base64 -w0 walley-release.jks` |
| `KEYSTORE_PASSWORD` | the keystore password |
| `KEY_ALIAS` | `walley` |
| `KEY_PASSWORD` | the key password |

Keep the `.jks` file and its passwords somewhere safe. If they're lost, existing installs can't be
updated and everyone has to uninstall and reinstall.

To publish a release, bump `versionName` / `versionCode` in `app/build.gradle.kts`, add
`fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`, commit, then:

```bash
git tag v1.2.3
git push origin v1.2.3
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

The governing idea is that a wallpaper only has to be right **when somebody is looking at it**,
which is a much weaker requirement than firing on time.

**The countdown is a persisted deadline** (`next_switch_at` in `wallpaper_settings`), not a delay
held by whichever timer happens to be running. This matters: a surface recreation, a visibility
change and an album reload all re-arm the schedule, and when each of those re-armed from *now* the
countdown was reset far more often than a five-minute interval could elapse, so the slideshow
never advanced at all. Only `restart()` resets the deadline; `start()` resumes it and is safe to
call as often as you like.

Against that deadline, three things can advance the wallpaper:

1. **While the wallpaper is on screen**, the engine ticks itself with a `Handler`, posted for
   whatever is *left* of the deadline. This is exact, costs nothing because the wallpaper is
   already running, and is what makes sub-minute intervals work.
2. **While it is on screen**, `WallpaperScheduler` also arms an inexact `setAndAllowWhileIdle`
   alarm as a safety net for a stalled `Handler`, with `WallpaperSwitchWorker` behind it. For
   short intervals the `Handler` keeps pushing these out, so in practice they rarely fire.
3. **When it comes back on screen**, `catchUpIfOverdue()` advances immediately if more than an
   interval has passed since `last_switch_time`. One image, however long we were away — the user
   only sees one, and burning a slot per elapsed interval would tear through the shuffle deck.

**Nothing at all is scheduled while the wallpaper is off screen.** No alarms, no wakeups, no
decoding a picture nobody can see; an overnight idle costs zero wakeups even at a thirty-second
interval. A switch "due" at 3am simply happens as the user unlocks, which from their side is
indistinguishable from having happened on time.

For that to be true the catch-up has to be *instant*, which is what `preloadNextImage()` is for.
It pulls the next image off the queue early and decodes it on a background thread — when the
wallpaper goes off screen, and after every switch — so showing it is a pointer swap. Without it
the catch-up put a full read-and-decode on the main thread at the moment of unlock, and the
previous image visibly sat there for a beat before changing. The preload is dropped whenever the
queue resets (`queueGeneration` also invalidates a decode that was already in flight) and when
`onTrimMemory` asks for memory back, since it is a whole screen-sized bitmap held purely for
smoothness.

That last point is also why exact alarms are not worth pursuing. Everything they would improve is
either already exact (the on-screen `Handler`) or invisible (anything off screen), so the
`SCHEDULE_EXACT_ALARM` permission — restricted by Google Play to alarm and calendar apps — would
buy nothing but wakeups. There is no foreground service for the same reason, plus a slideshow does
not qualify for any Play-approved `foregroundServiceType`, and an FGS would not exempt alarms from
Doze anyway.

Because more than one source can fire for the same slot, `executeScheduledUpdate()` ignores any
tick arriving within a quarter of the interval of the last one, capped at ten seconds so a long
interval cannot swallow an alarm that genuinely ran late.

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

## Support

Walley is a free side project. If it brightens your screen, you can
[buy me a coffee on Ko-fi](https://ko-fi.com/radixtrator). Starring the repo and reporting bugs help too.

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
- Wallpapers in the screenshots are from [GNOME Backgrounds](https://gitlab.gnome.org/GNOME/gnome-backgrounds) (CC BY-SA 3.0)

## Licence

[MIT](LICENSE) © Lucas Plabst
