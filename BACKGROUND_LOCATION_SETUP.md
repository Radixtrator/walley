# Background Location Permission Setup

## What Was Fixed

### 1. **Added Background Location Permission**
Location-based wallpaper rules need to work even when the app is closed. This requires the `ACCESS_BACKGROUND_LOCATION` permission.

### 2. **Proper Permission Request Flow**
Android 10+ (API 29+) has strict requirements for background location:
- ✓ Must request foreground location FIRST
- ✓ Then request background location SEPARATELY
- ✓ Must show user explanation before requesting background location
- ✓ User must select "Allow all the time" (not just "While using the app")

### 3. **Location Service Configuration**
The `LocationRuleService` is now properly configured as a foreground service with location type.

## Changes Made

### AndroidManifest.xml
```xml
<!-- Added permissions -->
<uses-permission android:name="android.permission.ACCESS_BACKGROUND_LOCATION" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_LOCATION" />

<!-- Updated service declaration -->
<service android:name=".LocationRuleService"
    android:foregroundServiceType="location"
    android:exported="false" />
```

### SettingsFragment.kt
Implemented a **3-step permission request flow**:

#### Step 1: Foreground Location
- Requests `ACCESS_FINE_LOCATION` and `ACCESS_COARSE_LOCATION`
- Required before background location can be requested

#### Step 2: Background Location (Android 10+)
- Shows explanation dialog: *"To change wallpapers based on your location even when the app is closed, please grant 'Allow all the time' permission"*
- Requests `ACCESS_BACKGROUND_LOCATION`
- Only on Android 10 (API 29) and above

#### Step 3: Notifications (Android 13+)
- Requests `POST_NOTIFICATIONS` permission
- Required for foreground service notification
- Only on Android 13 (API 33) and above

## How It Works

### User Experience Flow:

1. **User enables "Location Rules" toggle**
   
2. **First dialog (if needed)**: 
   - Request: "Allow Wall-E to access this device's location?"
   - User must select: "While using the app" or "Only this time"

3. **Second dialog (Android 10+)**:
   - App shows explanation: Why background location is needed
   - User clicks "Continue"
   - Request: "Allow Wall-E to access this device's location?"
   - **User must select: "Allow all the time"** (critical!)

4. **Third dialog (Android 13+)**:
   - Request: "Allow Wall-E to send you notifications?"
   - User selects: "Allow" or "Don't allow"

5. **Service starts**:
   - Persistent notification appears: "Location Rules Active"
   - Service monitors location in background
   - Wallpaper changes based on location rules

### Error Handling:

- **Foreground location denied**: 
  - Toast: "Location permission is required for location-based rules"
  - Toggle switches back off

- **Background location denied**:
  - Dialog: "Background Location Required - Please select 'Allow all the time' in the permission settings"
  - Toggle switches back off

- **Notification permission denied**:
  - Toast: "Notification permission is needed to run location service"
  - Toggle switches back off

## Testing the Permissions

### Test Scenario 1: Fresh Install
1. Install app
2. Go to Settings
3. Enable "Location Rules" toggle
4. Grant all permissions when prompted
5. Verify notification appears: "Location Rules Active"

### Test Scenario 2: Partial Permissions
1. Grant foreground location only (select "While using the app")
2. Deny background location (don't select "Allow all the time")
3. Verify toggle switches back off
4. Verify helpful error message is shown

### Test Scenario 3: Re-enable After Denial
1. Deny background location
2. Go to Android Settings > Apps > Wall-E > Permissions > Location
3. Select "Allow all the time"
4. Return to app
5. Enable "Location Rules" toggle
6. Should work without re-requesting (already granted)

## Android Version Differences

### Android 9 and below (API 28-)
- Only needs foreground location permission
- No separate background location permission exists
- Simpler flow: Request location → Start service

### Android 10, 11, 12 (API 29-32)
- Requires foreground location first
- Then background location separately
- No notification permission needed

### Android 13 and above (API 33+)
- Requires foreground location first
- Then background location separately
- **Plus** notification permission for foreground service

## Common Issues

### "Background location not working"
**Cause**: User selected "While using the app" instead of "Allow all the time"
**Fix**: Go to Settings > Apps > Wall-E > Permissions > Location > "Allow all the time"

### "Permission dialog doesn't show background option"
**Cause**: Foreground location not granted first
**Fix**: The app now handles this automatically with the 3-step flow

### "Service stops immediately"
**Cause**: Notification permission denied on Android 13+
**Fix**: Grant notification permission or target API < 33

## Privacy & Battery Considerations

### User Transparency:
- Clear explanation before requesting each permission
- Persistent notification when service is running
- User can see exactly when location is being monitored

### Battery Optimization:
- Service only runs when location rules are enabled
- Consider using geofencing instead of continuous location updates
- Use `PRIORITY_BALANCED_POWER_ACCURACY` for location requests

### Best Practices Implemented:
✓ Request minimum necessary permissions
✓ Explain why each permission is needed
✓ Graceful degradation if permissions denied
✓ Respect user's permission choices
✓ Show persistent notification during monitoring
✓ Allow user to disable service easily

## Future Improvements

Consider implementing:
- Geofencing API for battery efficiency
- Significant location changes only
- Respect battery saver mode
- Smart scheduling (only check location when device moves)
- Location rule enable/disable per rule
