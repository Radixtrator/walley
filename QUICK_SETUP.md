# Quick Setup Commands

## Get SHA-1 Fingerprint for Google Maps API

Run this command in your project directory (PowerShell):

```powershell
.\gradlew signingReport
```

Look for the output under `Variant: debug` > `Config: debug` > `SHA1`:
```
SHA1: XX:XX:XX:XX:XX:XX:XX:XX:XX:XX:XX:XX:XX:XX:XX:XX:XX:XX:XX:XX
```

Copy this entire SHA-1 value and use it when restricting your Google Maps API key.

## Alternative Method (if above doesn't work)

```powershell
keytool -list -v -keystore "$env:USERPROFILE\.android\debug.keystore" -alias androiddebugkey -storepass android -keypass android
```

## Build and Run

After setting up your API key:

```powershell
.\gradlew clean
.\gradlew assembleDebug
```

Then install on your device or run from Android Studio.
