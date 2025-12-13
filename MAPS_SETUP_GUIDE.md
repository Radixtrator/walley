# Google Maps API Setup Guide

## Problem
The map in the location selector doesn't show up because you need a valid Google Maps API key.

## Solution

### Step 1: Get a Google Maps API Key

1. Go to the [Google Cloud Console](https://console.cloud.google.com/)
2. Create a new project or select an existing one
3. Enable the **Maps SDK for Android**:
   - Click on "APIs & Services" > "Library"
   - Search for "Maps SDK for Android"
   - Click on it and press "Enable"
4. Create an API Key:
   - Go to "APIs & Services" > "Credentials"
   - Click "+ CREATE CREDENTIALS" > "API Key"
   - A new API key will be created
   - **Important**: Click "RESTRICT KEY" to secure it

### Step 2: Restrict Your API Key (Security Best Practice)

1. Under "Application restrictions", select "Android apps"
2. Click "+ Add an item"
3. Enter your app's package name: `com.radixtrator.wall_e`
4. Get your SHA-1 certificate fingerprint:
   - Open a terminal in your project directory
   - Run: `gradlew signingReport` (Windows PowerShell)
   - Copy the SHA-1 fingerprint from the "debug" variant
5. Paste the SHA-1 into the restriction settings
6. Under "API restrictions", select "Restrict key"
7. Check "Maps SDK for Android"
8. Click "Save"

### Step 3: Add API Key to Your App

1. Open `app/src/main/AndroidManifest.xml`
2. Find this line:
   ```xml
   <meta-data
       android:name="com.google.android.geo.API_KEY"
       android:value="YOUR_API_KEY" />
   ```
3. Replace `YOUR_API_KEY` with your actual API key from Step 1

### Step 4: Test

1. Build and run your app
2. Go to Settings > Add Location Rule
3. Click "Select Location"
4. The map should now display!

## Troubleshooting

### Map still doesn't show
- Make sure you've enabled billing on your Google Cloud project (required for Maps API)
- Check the Logcat for any error messages starting with "Google Maps"
- Verify your API key is correctly copied (no extra spaces)
- Wait a few minutes after creating/restricting the key (changes can take time to propagate)

### "This app won't run unless you update Google Play services"
- Update Google Play Services on your device/emulator

### Map shows but is gray/blank
- Check that location permissions are granted
- Verify the API key restrictions match your app's package name and SHA-1

## Free Tier
Google Maps provides a generous free tier:
- $200 free credit every month
- For personal/testing use, you likely won't exceed this

## Security Note
**Never commit your API key to version control!** 

To keep it secure, you can:
1. Add `local.properties` to `.gitignore` (already done)
2. Store the API key in `local.properties`:
   ```
   MAPS_API_KEY=your_actual_key_here
   ```
3. Reference it in `build.gradle.kts`:
   ```kotlin
   android {
       defaultConfig {
           val properties = Properties()
           properties.load(project.rootProject.file("local.properties").inputStream())
           manifestPlaceholders["MAPS_API_KEY"] = properties.getProperty("MAPS_API_KEY", "")
       }
   }
   ```
4. Use it in `AndroidManifest.xml`:
   ```xml
   <meta-data
       android:name="com.google.android.geo.API_KEY"
       android:value="${MAPS_API_KEY}" />
   ```
