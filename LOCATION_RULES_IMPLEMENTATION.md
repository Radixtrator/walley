# Location-Based Album Switching Implementation

## Overview

The app now supports automatic album switching based on your location! When you enter or leave specific locations, the app automatically activates the albums you've configured for that location.

## How It Works

### 1. **Location Rules**
Each location rule contains:
- **Location Name**: "Home", "Work", "Gym", etc.
- **GPS Coordinates**: Latitude and longitude
- **Radius**: 50m to 5km trigger zone
- **Trigger Type**: On Arrive or On Leave
- **Albums**: Which albums to activate

### 2. **Location Monitoring**
- The `LocationRuleService` runs as a foreground service
- Checks your location every 30 seconds (battery optimized)
- Compares your current location to all location rules
- Triggers album changes when you enter/leave zones

### 3. **Album Activation**
When a location rule triggers:
- All albums are deactivated
- Only the albums specified in the rule are activated
- A notification shows which rule was triggered

## Implementation Details

### **LocationRuleService**

**Purpose**: Background service that monitors your location and triggers album changes

**Key Features**:
- Uses `FusedLocationProviderClient` for location updates
- Update interval: 30 seconds (configurable)
- Priority: `PRIORITY_BALANCED_POWER_ACCURACY` (battery efficient)
- Tracks which zones you're currently inside
- Prevents duplicate triggers (only fires on enter/exit)

**Logic Flow**:
```
1. Get location update
2. For each location rule:
   - Calculate distance to rule location
   - Check if inside radius (distance <= radiusMeters)
   - Compare with previous state
   - If state changed:
     * On Arrive trigger: User just entered zone
     * On Leave trigger: User just left zone
3. Activate configured albums
4. Show notification
```

**Distance Calculation**:
```kotlin
val ruleLocation = Location("").apply {
    latitude = rule.latitude
    longitude = rule.longitude
}
val distance = currentLocation.distanceTo(ruleLocation)
val isInsideZone = distance <= rule.radiusMeters
```

### **LocationRuleViewModel**

**Purpose**: Manages location rules persistence and state

**Features**:
- Stores rules in SharedPreferences (JSON format)
- Provides LiveData for UI updates
- Add/delete/query location rules

**Storage**:
```kotlin
sharedPreferences: "location_rules_prefs"
key: "location_rules"
format: JSON array of LocationRule objects
```

### **Data Models**

**LocationRule**:
```kotlin
data class LocationRule(
    val id: Long,                  // Unique identifier
    val locationName: String,      // Display name
    val latitude: Double,          // GPS latitude
    val longitude: Double,         // GPS longitude
    val triggerOnArrive: Boolean,  // true = on enter, false = on leave
    val albumIds: List<Long>,      // Albums to activate
    val radiusMeters: Float        // Trigger zone radius (50-5000m)
)
```

### **UI Components**

**AddLocationRuleDialogFragment**:
- Location name input
- Map picker for coordinates
- Radius slider (50m - 5km)
- Trigger type switch (Arrive/Leave)
- Album selection list

**LocationRuleAdapter**:
- Displays location rules in RecyclerView
- Shows: Name, trigger type, album count, radius

## Permissions Required

### Foreground Location (Required)
```xml
<uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />
<uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />
```

### Background Location (Required for continuous monitoring)
```xml
<uses-permission android:name="android.permission.ACCESS_BACKGROUND_LOCATION" />
```

### Foreground Service
```xml
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_LOCATION" />
```

## User Flow

### Setting Up a Location Rule

1. **Go to Settings** → Enable "Location Rules" toggle
2. **Grant Permissions**:
   - Foreground location (Fine & Coarse)
   - Background location (Android 10+)
   - Post notifications
3. **Tap "Add Location Rule"**
4. **Configure Rule**:
   - Enter location name (e.g., "Home")
   - Tap "Select Location" → Choose on map
   - Adjust radius slider (default 100m)
   - Choose trigger type (Arrive/Leave)
   - Select which albums to activate
5. **Tap "Add"**

### How It Triggers

**Example: "Home" Rule**
- Location: Your home GPS coordinates
- Radius: 200 meters
- Trigger: On Arrive
- Albums: "Family Photos", "Art"

**When you arrive home**:
1. Service detects you're within 200m of home
2. Deactivates all other albums
3. Activates "Family Photos" and "Art"
4. Shows notification: "'Home' - Activated 2 album(s)"
5. Wallpaper slideshow now shows only those albums

**When you leave home**:
- Service detects you've exited the 200m zone
- Remembers you've left (won't retrigger until you enter again)

## Battery Optimization

### Efficient Location Updates
- **Interval**: 30 seconds (configurable)
- **Priority**: Balanced power/accuracy
- **Minimum interval**: 10 seconds (prevents excessive updates)

### Smart Triggering
- Only triggers on state change (enter/exit)
- Tracks active zones to prevent duplicate triggers
- No processing if no rules are defined

### Best Practices for Users
- Use larger radii for areas you spend time in
- Avoid overlapping location rules
- Disable service when not needed

## Notifications

### Persistent Notification (While Running)
- **Title**: "Location Rules Active"
- **Text**: "Monitoring your location to apply wallpaper rules."
- **Importance**: Low (doesn't make sound)

### Trigger Notification
- **Title**: "Location Rule Activated"
- **Text**: "'[Location Name]' - Activated [X] album(s)"
- **Importance**: Default
- **Auto-cancel**: Yes (dismisses when tapped)

## Configuration

### Update Intervals (in LocationRuleService.kt)
```kotlin
private const val UPDATE_INTERVAL_MS = 30000L        // 30 seconds
private const val FASTEST_UPDATE_INTERVAL_MS = 10000L // 10 seconds
```

**To change**:
- Increase for better battery life (slower response)
- Decrease for faster detection (more battery use)

### Radius Limits (in dialog_add_location_rule.xml)
```xml
android:valueFrom="50"     <!-- Minimum 50m -->
android:valueTo="5000"     <!-- Maximum 5km -->
android:stepSize="50"      <!-- 50m increments -->
```

## Testing

### How to Test Location Rules

1. **Enable Mock Locations** (Developer Options)
2. **Use GPS Testing App** (e.g., "Fake GPS Location")
3. **Set Location** to rule coordinates
4. **Watch Logcat** for:
   ```
   LocationRuleService: Rule 'Home': distance=50m, radius=100m, inside=true
   LocationRuleService: Triggering rule 'Home' on ARRIVE
   LocationRuleService: Activated 2 albums for rule 'Home'
   ```

### Debug Logging

All location rule logic logs to `LocationRuleService` tag:
```kotlin
private const val TAG = "LocationRuleService"
```

Filter logcat:
```
adb logcat -s LocationRuleService
```

## Troubleshooting

### Service Not Starting
- Check location permissions granted
- Check "Location Rules" toggle is ON
- Check background location permission (Android 10+)

### Rules Not Triggering
- Verify rule saved (check Settings)
- Check GPS is enabled
- Verify you're within the radius
- Check logcat for distance calculations

### Battery Drain
- Reduce update frequency
- Use larger radii (less processing)
- Disable when not needed

## Future Enhancements

### Possible Improvements
- **Geofencing API**: More battery efficient for stationary zones
- **Time-based rules**: Combine location + time of day
- **Smart learning**: Suggest rules based on frequent locations
- **Rule priority**: Handle overlapping zones
- **Wi-Fi triggers**: Use Wi-Fi SSID as location proxy (no GPS needed)

## Technical Notes

### Why FusedLocationProviderClient?
- More accurate than GPS alone
- Uses Wi-Fi, cell towers, and GPS
- Battery optimized
- Standard Android Location Services

### Why 30-second intervals?
- Balance between responsiveness and battery
- Most users stay in locations for minutes/hours
- Can detect zone changes within 30 seconds
- Adjustable if needed

### Thread Safety
- LocationCallback runs on Main thread (Looper.getMainLooper())
- SharedPreferences operations are synchronous but fast
- No background thread needed for current implementation

## Example Scenarios

### Scenario 1: Home & Work
```
Rule 1: "Home"
- Location: Home GPS
- Radius: 200m
- Trigger: On Arrive
- Albums: "Family", "Personal"

Rule 2: "Work"  
- Location: Office GPS
- Radius: 100m
- Trigger: On Arrive
- Albums: "Minimal", "Professional"
```

### Scenario 2: Gym Motivation
```
Rule: "Gym"
- Location: Gym GPS
- Radius: 50m
- Trigger: On Arrive
- Albums: "Motivation Quotes", "Fitness Goals"
```

### Scenario 3: Travel Mode
```
Rule: "Home"
- Location: Home GPS
- Radius: 500m
- Trigger: On Leave
- Albums: "Travel Photos", "Adventures"
```

## Summary

The location-based album switching system provides:
- ✅ Automatic album changes based on location
- ✅ Customizable trigger zones (radius)
- ✅ Arrive/Leave triggers
- ✅ Battery-optimized monitoring
- ✅ Persistent storage
- ✅ User-friendly setup
- ✅ Notification feedback
- ✅ Privacy-friendly (no data sent anywhere)

All location processing happens on-device. No data is sent to any server. The app only uses location to determine which albums to show.
