# Location Rule Dialog Fixes

## Issues Fixed

### 1. **Crash on Dialog Creation**
**Problem**: The dialog was attempting to cast `parentFragment` to get the listener, but this could fail or return null.

**Solution**: 
- Properly access the parent fragment using `parentFragment as? AddLocationRuleDialogListener`
- Added null-safe calls to prevent crashes

### 2. **View Reference Issue**
**Problem**: The `mapActivityResultLauncher` was trying to access `view?.findViewById()`, but `view` was a local variable in `onCreateDialog()`.

**Solution**:
- Added `dialogView` class-level property to store the dialog view reference
- Updated the launcher to use `dialogView` instead of `view`

### 3. **Validation**
**Problem**: Users could add location rules without selecting a location or albums, leading to invalid data.

**Solution**:
- Added validation before creating the LocationRule
- Implemented dynamic Add button state management
- Button is only enabled when:
  - Location name is entered
  - Location coordinates are selected (not 0,0)
  - At least one album is selected

### 4. **Better UX**
**Features Added**:
- Add button starts disabled
- Add button dynamically enables/disables based on form completion
- Text watcher on location name field
- Album selection triggers button state update
- Location selection triggers button state update
- Clear visual feedback for missing requirements

## How It Works Now

1. User clicks "Add Location Rule"
2. Dialog opens with Add button **disabled**
3. User must:
   - Enter a location name
   - Click "Select Location" and pick coordinates on map
   - Select at least one album from the list
4. Add button becomes **enabled** only when all requirements are met
5. Clicking Add creates a valid LocationRule and adds it to the list

## Code Changes

### Class-Level Properties
```kotlin
private var dialogView: View? = null
private var addButton: Button? = null
private var locationNameEditText: EditText? = null
private val selectedAlbumIds = mutableListOf<Long>()
```

### Validation Function
```kotlin
private fun updateAddButtonState() {
    addButton?.isEnabled = (locationNameEditText?.text?.toString()?.isNotEmpty() == true) &&
                           (selectedLatitude != 0.0 || selectedLongitude != 0.0) &&
                           selectedAlbumIds.isNotEmpty()
}
```

### Integration Points
- Called when location name changes (TextWatcher)
- Called when location is selected (mapActivityResultLauncher)
- Called when albums are selected/deselected (setOnItemClickListener)
- Called when album list loads (albums.observe)
