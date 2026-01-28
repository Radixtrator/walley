package com.radixtrator.wall_e.ui

import android.Manifest
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.recyclerview.widget.LinearLayoutManager
import com.bumptech.glide.Glide
import com.radixtrator.wall_e.GeofenceManager
import com.radixtrator.wall_e.LocationRuleService
import com.radixtrator.wall_e.MyWallpaperService
import com.radixtrator.wall_e.R
import com.radixtrator.wall_e.data.LocationRule
import com.radixtrator.wall_e.databinding.FragmentSettingsBinding

class SettingsFragment : Fragment(), AddLocationRuleDialogFragment.AddLocationRuleDialogListener {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private lateinit var locationRuleAdapter: LocationRuleAdapter
    
    private val albumViewModel: AlbumViewModel by activityViewModels {
        AlbumViewModelFactory(requireActivity().application)
    }
    
    private val locationRuleViewModel: LocationRuleViewModel by activityViewModels {
        LocationRuleViewModelFactory(requireActivity().application)
    }

    // Step 1: Request foreground location permissions
    private val requestForegroundLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fineLocationGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarseLocationGranted = permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        
        if (fineLocationGranted || coarseLocationGranted) {
            // Foreground location granted, now request background location
            requestBackgroundLocationPermission()
        } else {
            Toast.makeText(requireContext(), "Location permission is required for location-based rules", Toast.LENGTH_LONG).show()
        }
    }

    // Step 2: Request background location permission (Android 10+)
    private val requestBackgroundLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            // Also check for notification permission on Android 13+
            checkNotificationPermissionAndStart()
        } else {
            AlertDialog.Builder(requireContext())
                .setTitle("Background Location Required")
                .setMessage("To change wallpapers based on your location, this app needs background location access. Please select 'Allow all the time' in the permission settings.")
                .setPositiveButton("OK", null)
                .show()
        }
    }

    // Step 3: Request notification permission (Android 13+)
    private val requestNotificationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            startLocationService()
        } else {
            Toast.makeText(requireContext(), "Notification permission is needed to run location service", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Set up wallpaper warning banner
        binding.setWallpaperButton.setOnClickListener {
            val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
            intent.putExtra(
                WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                ComponentName(requireContext(), MyWallpaperService::class.java)
            )
            startActivity(intent)
        }
        checkWallpaper()

        // Current wallpaper banner setup
        setupCurrentWallpaperBanner()

        // Time-based rule setup
        binding.randomOrderSwitch.setOnCheckedChangeListener { _, _ -> saveSettings() }
        binding.doubleTapSwitch.setOnCheckedChangeListener { _, _ -> saveSettings() }
        binding.blurLockscreenSwitch.setOnCheckedChangeListener { _, isChecked ->
            // Show/hide blur strength slider based on switch state
            binding.blurStrengthLabel.visibility = if (isChecked) View.VISIBLE else View.GONE
            binding.blurStrengthValue.visibility = if (isChecked) View.VISIBLE else View.GONE
            binding.blurStrengthSlider.visibility = if (isChecked) View.VISIBLE else View.GONE
            saveSettings()
        }
        binding.blurStrengthSlider.addOnChangeListener { _, value, _ ->
            binding.blurStrengthValue.text = value.toInt().toString()
            saveSettings()
        }
        ArrayAdapter.createFromResource(
            requireContext(),
            R.array.time_units,
            android.R.layout.simple_spinner_item
        ).also { adapter ->
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            binding.intervalUnitSpinner.adapter = adapter
        }
        binding.intervalUnitSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                saveSettings()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        binding.intervalValueEditText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                saveSettings()
            }
        })
        loadSettings()

        // Location-based rule setup
        locationRuleAdapter = LocationRuleAdapter(
            onToggleRule = { rule, isEnabled ->
                locationRuleViewModel.toggleLocationRule(rule.id, isEnabled)
                manageLocationService()
            },
            onEditRule = { rule ->
                val editDialog = AddLocationRuleDialogFragment.newInstance(rule)
                editDialog.show(childFragmentManager, "EditLocationRuleDialog")
            },
            onDeleteRule = { rule ->
                locationRuleViewModel.deleteLocationRule(rule.id)
                manageLocationService()
            }
        )
        binding.locationRulesRecyclerView.apply {
            layoutManager = LinearLayoutManager(context)
            adapter = locationRuleAdapter
        }
        binding.addLocationRuleButton.setOnClickListener {
            AddLocationRuleDialogFragment().show(childFragmentManager, "AddLocationRuleDialog")
        }
        loadLocationRules()
        
        // Check if service should be running based on enabled rules
        manageLocationService()
    }

    private fun saveSettings() {
        val intervalValue = binding.intervalValueEditText.text.toString().toIntOrNull() ?: 0
        val intervalUnitPosition = binding.intervalUnitSpinner.selectedItemPosition
        val isRandom = binding.randomOrderSwitch.isChecked
        val doubleTapEnabled = binding.doubleTapSwitch.isChecked
        val blurLockscreen = binding.blurLockscreenSwitch.isChecked
        val blurStrength = binding.blurStrengthSlider.value.toInt()
        
        // Save to SharedPreferences
        val sharedPreferences = requireContext().getSharedPreferences("wallpaper_settings", android.content.Context.MODE_PRIVATE)
        sharedPreferences.edit().apply {
            putInt("interval_value", intervalValue)
            putInt("interval_unit", intervalUnitPosition) // 0=seconds, 1=minutes, 2=hours
            putBoolean("random_order", isRandom)
            putBoolean("double_tap_enabled", doubleTapEnabled)
            putBoolean("blur_lockscreen", blurLockscreen)
            putInt("blur_strength", blurStrength)
            apply()
        }
    }

    private fun loadSettings() {
        val sharedPreferences = requireContext().getSharedPreferences("wallpaper_settings", android.content.Context.MODE_PRIVATE)
        val intervalValue = sharedPreferences.getInt("interval_value", 5)
        val intervalUnit = sharedPreferences.getInt("interval_unit", 1) // Default to minutes
        val isRandom = sharedPreferences.getBoolean("random_order", false)
        val doubleTapEnabled = sharedPreferences.getBoolean("double_tap_enabled", true)
        val blurLockscreen = sharedPreferences.getBoolean("blur_lockscreen", false)
        val blurStrength = sharedPreferences.getInt("blur_strength", 50)
        
        binding.intervalValueEditText.setText(intervalValue.toString())
        binding.intervalUnitSpinner.setSelection(intervalUnit)
        binding.randomOrderSwitch.isChecked = isRandom
        binding.doubleTapSwitch.isChecked = doubleTapEnabled
        binding.blurLockscreenSwitch.isChecked = blurLockscreen
        binding.blurStrengthSlider.value = blurStrength.toFloat()
        binding.blurStrengthValue.text = blurStrength.toString()
        
        // Set initial visibility of blur strength controls
        binding.blurStrengthLabel.visibility = if (blurLockscreen) View.VISIBLE else View.GONE
        binding.blurStrengthValue.visibility = if (blurLockscreen) View.VISIBLE else View.GONE
        binding.blurStrengthSlider.visibility = if (blurLockscreen) View.VISIBLE else View.GONE
    }

    private fun setupCurrentWallpaperBanner() {
        // Get current wallpaper URI from shared preferences
        val sharedPreferences = requireContext().getSharedPreferences("wallpaper_settings", android.content.Context.MODE_PRIVATE)
        val currentWallpaperUri = sharedPreferences.getString("current_wallpaper_uri", null)
        
        if (currentWallpaperUri != null) {
            // Load thumbnail
            Glide.with(this)
                .load(Uri.parse(currentWallpaperUri))
                .thumbnail(0.1f)
                .centerCrop()
                .into(binding.currentWallpaperThumbnail)
            
            // Update info text
            val fileName = Uri.parse(currentWallpaperUri).lastPathSegment ?: "Unknown"
            binding.currentWallpaperInfo.text = fileName
            
            // Update last switch time
            updateLastSwitchTime()
            
            // Set click listener to open in file explorer/gallery
            binding.goToCurrentButton.isEnabled = true
            binding.goToCurrentButton.setOnClickListener {
                try {
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(Uri.parse(currentWallpaperUri), "image/*")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(intent)
                } catch (e: Exception) {
                    Toast.makeText(requireContext(), "Could not open file: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        } else {
            binding.currentWallpaperInfo.text = "No wallpaper set"
            binding.lastSwitchTime.text = "Last switched: --"
            binding.goToCurrentButton.isEnabled = false
        }
    }
    
    private fun updateLastSwitchTime() {
        val sharedPreferences = requireContext().getSharedPreferences("wallpaper_settings", android.content.Context.MODE_PRIVATE)
        val lastSwitchTime = sharedPreferences.getLong("last_switch_time", 0)
        
        if (lastSwitchTime > 0) {
            val elapsed = System.currentTimeMillis() - lastSwitchTime
            val timeAgo = formatTimeAgo(elapsed)
            binding.lastSwitchTime.text = "Last switched: $timeAgo"
        } else {
            binding.lastSwitchTime.text = "Last switched: --"
        }
    }
    
    private fun formatTimeAgo(millis: Long): String {
        val seconds = millis / 1000
        val minutes = seconds / 60
        val hours = minutes / 60
        val days = hours / 24
        
        return when {
            days > 0 -> "$days day${if (days > 1) "s" else ""} ago"
            hours > 0 -> "$hours hour${if (hours > 1) "s" else ""} ago"
            minutes > 0 -> "$minutes minute${if (minutes > 1) "s" else ""} ago"
            else -> "$seconds second${if (seconds != 1L) "s" else ""} ago"
        }
    }

    private fun loadLocationRules() {
        locationRuleViewModel.locationRules.observe(viewLifecycleOwner) { rules ->
            locationRuleAdapter.updateRules(rules)
        }
    }

    private fun checkPermissionsAndStartService() {
        // Step 1: Check if foreground location permissions are granted
        val hasFineLocation = ContextCompat.checkSelfPermission(
            requireContext(), 
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        
        val hasCoarseLocation = ContextCompat.checkSelfPermission(
            requireContext(),
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasFineLocation && !hasCoarseLocation) {
            // Request foreground location first
            requestForegroundLocationLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        } else {
            // Foreground location already granted, check background
            requestBackgroundLocationPermission()
        }
    }

    private fun requestBackgroundLocationPermission() {
        // Android 10 (API 29) and above require background location permission
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val hasBackgroundLocation = ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED

            if (!hasBackgroundLocation) {
                // Show explanation before requesting
                AlertDialog.Builder(requireContext())
                    .setTitle("Background Location Needed")
                    .setMessage("To change wallpapers based on your location even when the app is closed, please grant 'Allow all the time' permission in the next screen.")
                    .setPositiveButton("Continue") { _, _ ->
                        requestBackgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            } else {
                checkNotificationPermissionAndStart()
            }
        } else {
            // Below Android 10, foreground location is sufficient
            checkNotificationPermissionAndStart()
        }
    }

    private fun checkNotificationPermissionAndStart() {
        // Android 13 (API 33) and above require notification permission
        // But for geofencing, we don't actually need it since we're not using a foreground service
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val hasNotificationPermission = ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED

            if (!hasNotificationPermission) {
                requestNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                setupGeofences()
            }
        } else {
            setupGeofences()
        }
    }

    private fun setupGeofences() {
        val geofenceManager = GeofenceManager(requireContext())
        val rules = locationRuleViewModel.getAllLocationRules()
        geofenceManager.setupGeofences(rules)
        Toast.makeText(context, "Location rules activated", Toast.LENGTH_SHORT).show()
    }

    private fun removeGeofences() {
        val geofenceManager = GeofenceManager(requireContext())
        geofenceManager.removeAllGeofences()
    }

    private fun startLocationService() {
        // Deprecated - now using geofencing
        setupGeofences()
    }

    private fun stopLocationService() {
        // Deprecated - now using geofencing
        removeGeofences()
    }

    private fun manageLocationService() {
        // Check if any rule is enabled
        val hasEnabledRules = locationRuleViewModel.getAllLocationRules().any { it.isEnabled }
        
        android.util.Log.d("SettingsFragment", "manageLocationService: hasEnabledRules=$hasEnabledRules")
        
        if (hasEnabledRules) {
            checkPermissionsAndStartService()
        } else {
            stopLocationService()
        }
    }

    override fun onResume() {
        super.onResume()
        // Refresh current wallpaper banner when returning to settings
        setupCurrentWallpaperBanner()
        // Check if wallpaper is set
        checkWallpaper()
    }

    private fun checkWallpaper() {
        val wallpaperManager = WallpaperManager.getInstance(requireContext())
        val wallpaperInfo = wallpaperManager.wallpaperInfo
        if (wallpaperInfo != null && wallpaperInfo.packageName == requireContext().packageName) {
            binding.setWallpaperBanner.visibility = View.GONE
        } else {
            binding.setWallpaperBanner.visibility = View.VISIBLE
        }
    }

    override fun onLocationRuleAdded(rule: LocationRule) {
        // Check if we're updating an existing rule or adding a new one
        val existingRules = locationRuleViewModel.getAllLocationRules()
        if (existingRules.any { it.id == rule.id }) {
            locationRuleViewModel.updateLocationRule(rule)
        } else {
            locationRuleViewModel.addLocationRule(rule)
        }
        manageLocationService()  // Start service if this is the first enabled rule
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}