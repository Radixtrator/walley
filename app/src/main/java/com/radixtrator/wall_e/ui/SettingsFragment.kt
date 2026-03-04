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
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.bumptech.glide.Glide
import com.radixtrator.wall_e.BackupManager
import com.radixtrator.wall_e.GeofenceManager
import com.radixtrator.wall_e.LocationRuleService
import com.radixtrator.wall_e.MyWallpaperService
import com.radixtrator.wall_e.PremiumActivity
import com.radixtrator.wall_e.PremiumManager
import com.radixtrator.wall_e.R
import com.radixtrator.wall_e.RulePriorityManager
import com.radixtrator.wall_e.TimeRuleScheduler
import com.radixtrator.wall_e.data.LocationRule
import com.radixtrator.wall_e.data.TimeRule
import com.radixtrator.wall_e.databinding.FragmentSettingsBinding

class SettingsFragment : Fragment(), 
    AddLocationRuleDialogFragment.AddLocationRuleDialogListener,
    AddTimeRuleDialogFragment.AddTimeRuleDialogListener {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private lateinit var locationRuleAdapter: LocationRuleAdapter
    private lateinit var timeRuleAdapter: TimeRuleAdapter
    private var isLoadingSettings = false
    
    private val albumViewModel: AlbumViewModel by activityViewModels {
        AlbumViewModelFactory(requireActivity().application)
    }
    
    private val locationRuleViewModel: LocationRuleViewModel by activityViewModels {
        LocationRuleViewModelFactory(requireActivity().application)
    }
    
    private val timeRuleViewModel: TimeRuleViewModel by activityViewModels {
        TimeRuleViewModelFactory(requireActivity().application)
    }

    // File picker for restore
    private val restoreFilePicker = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        uri?.let { performRestore(it) }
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
        
        // Setup menu using MenuProvider (replaces deprecated setHasOptionsMenu)
        setupMenu()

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
        loadLocationRules()
        
        // Check if service should be running based on enabled rules
        manageLocationService()
        
        // Time-based rules setup
        timeRuleAdapter = TimeRuleAdapter(
            onToggleRule = { rule, isEnabled ->
                timeRuleViewModel.toggleTimeRule(rule.id, isEnabled)
                manageTimeRules()
            },
            onEditRule = { rule ->
                val editDialog = AddTimeRuleDialogFragment.newInstance(rule)
                editDialog.show(childFragmentManager, "EditTimeRuleDialog")
            },
            onDeleteRule = { rule ->
                timeRuleViewModel.deleteTimeRule(rule.id)
                manageTimeRules()
            }
        )
        binding.timeRulesRecyclerView.apply {
            layoutManager = LinearLayoutManager(context)
            adapter = timeRuleAdapter
        }
        loadTimeRules()
        
        // Start time rule scheduler if there are enabled rules
        manageTimeRules()
        
        // Setup single FAB with popup menu
        setupAddRuleFab()
        
        // Setup collapsible rules section
        setupCollapsibleRulesSection()
        
        // Rule priority setup
        setupRulePriority()
    }
    
    private fun setupAddRuleFab() {
        binding.addRuleFab.setOnClickListener { view ->
            val popup = PopupMenu(requireContext(), view)
            popup.menu.add(0, 1, 0, "Time Rule").setIcon(android.R.drawable.ic_menu_recent_history)
            popup.menu.add(0, 2, 1, "Location Rule").setIcon(android.R.drawable.ic_menu_mylocation)
            
            // Try to show icons in popup menu
            try {
                val fieldPopup = PopupMenu::class.java.getDeclaredField("mPopup")
                fieldPopup.isAccessible = true
                val menuPopupHelper = fieldPopup.get(popup)
                val setForceShowIcon = menuPopupHelper.javaClass.getDeclaredMethod("setForceShowIcon", Boolean::class.java)
                setForceShowIcon.invoke(menuPopupHelper, true)
            } catch (e: Exception) {
                // Ignore if reflection fails
            }
            
            popup.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> {
                        AddTimeRuleDialogFragment().show(childFragmentManager, "AddTimeRuleDialog")
                        true
                    }
                    2 -> {
                        AddLocationRuleDialogFragment().show(childFragmentManager, "AddLocationRuleDialog")
                        true
                    }
                    else -> false
                }
            }
            popup.show()
        }
    }
    
    private fun setupMenu() {
        val menuHost: MenuHost = requireActivity()
        menuHost.addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                menuInflater.inflate(R.menu.menu_settings, menu)
                // Hide premium option if already premium
                menu.findItem(R.id.action_premium)?.isVisible = !PremiumManager.isPremiumUser()
            }
            
            override fun onPrepareMenu(menu: Menu) {
                // Update premium menu visibility each time menu is shown
                menu.findItem(R.id.action_premium)?.isVisible = !PremiumManager.isPremiumUser()
            }

            override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                return when (menuItem.itemId) {
                    R.id.action_premium -> {
                        startActivity(Intent(requireContext(), PremiumActivity::class.java))
                        true
                    }
                    R.id.action_backup -> {
                        performBackup()
                        true
                    }
                    R.id.action_restore -> {
                        AlertDialog.Builder(requireContext())
                            .setTitle("Restore Backup")
                            .setMessage("This will replace all your current albums, rules, and settings with the backup. Continue?")
                            .setPositiveButton("Restore") { _, _ ->
                                restoreFilePicker.launch("application/json")
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                        true
                    }
                    R.id.action_onboarding -> {
                        // Reset onboarding and show it again
                        com.radixtrator.wall_e.OnboardingActivity.resetOnboarding(requireContext())
                        startActivity(Intent(requireContext(), com.radixtrator.wall_e.OnboardingActivity::class.java))
                        true
                    }
                    R.id.action_about -> {
                        startActivity(Intent(requireContext(), com.radixtrator.wall_e.AboutActivity::class.java))
                        true
                    }
                    else -> false
                }
            }
        }, viewLifecycleOwner, Lifecycle.State.RESUMED)
    }
    
    private fun setupCollapsibleRulesSection() {
        var isExpanded = false
        
        // Setup premium upsell banner
        updateRulesPremiumUI()
        
        binding.unlockRulesButton.setOnClickListener {
            startActivity(Intent(requireContext(), PremiumActivity::class.java))
        }
        
        binding.rulesHeader.setOnClickListener {
            isExpanded = !isExpanded
            
            if (isExpanded) {
                binding.rulesContent.visibility = View.VISIBLE
                binding.rulesExpandIcon.rotation = 180f
            } else {
                binding.rulesContent.visibility = View.GONE
                binding.rulesExpandIcon.rotation = 0f
            }
        }
    }
    
    private fun updateRulesPremiumUI() {
        val isPremium = PremiumManager.canUseRules()
        
        // Show/hide premium banner and content based on premium status
        binding.premiumRulesBanner.visibility = if (isPremium) View.GONE else View.VISIBLE
        binding.rulesPremiumContent.visibility = if (isPremium) View.VISIBLE else View.GONE
        
        // Hide the FAB if user is not premium
        binding.addRuleFab.visibility = if (isPremium) View.VISIBLE else View.GONE
    }
    
    private fun setupRulePriority() {
        // Load current priority setting
        val currentPriority = RulePriorityManager.getPriority(requireContext())
        
        // Set the correct radio button
        if (currentPriority == RulePriorityManager.PRIORITY_LOCATION_FIRST) {
            binding.radioLocationFirst.isChecked = true
        } else {
            binding.radioTimeFirst.isChecked = true
        }
        
        // Listen for changes
        binding.rulePriorityRadioGroup.setOnCheckedChangeListener { _, checkedId ->
            val priority = when (checkedId) {
                R.id.radio_location_first -> RulePriorityManager.PRIORITY_LOCATION_FIRST
                R.id.radio_time_first -> RulePriorityManager.PRIORITY_TIME_FIRST
                else -> RulePriorityManager.PRIORITY_LOCATION_FIRST
            }
            RulePriorityManager.setPriority(requireContext(), priority)
        }
    }
    
    private fun performBackup() {
        val uri = BackupManager.createBackup(requireContext())
        if (uri != null) {
            Toast.makeText(
                requireContext(),
                "Backup saved to Downloads folder",
                Toast.LENGTH_LONG
            ).show()
        } else {
            Toast.makeText(
                requireContext(),
                "Failed to create backup",
                Toast.LENGTH_SHORT
            ).show()
        }
    }
    
    private fun performRestore(uri: Uri) {
        when (val result = BackupManager.restoreBackup(requireContext(), uri)) {
            is BackupManager.RestoreResult.Success -> {
                Toast.makeText(
                    requireContext(),
                    "Restored ${result.albumCount} albums, ${result.locationRuleCount} location rules, ${result.timeRuleCount} time rules",
                    Toast.LENGTH_LONG
                ).show()
                
                // Reload the UI to reflect restored data
                loadSettings()
                loadLocationRules()
                loadTimeRules()
                setupRulePriority()
                
                // Re-setup geofences and time rules
                manageLocationService()
                manageTimeRules()
            }
            is BackupManager.RestoreResult.Error -> {
                Toast.makeText(
                    requireContext(),
                    result.message,
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun saveSettings() {
        if (isLoadingSettings) return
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
        isLoadingSettings = true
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
        isLoadingSettings = false
    }

    private fun setupCurrentWallpaperBanner() {
        // Get current wallpaper URI from shared preferences
        val sharedPreferences = requireContext().getSharedPreferences("wallpaper_settings", android.content.Context.MODE_PRIVATE)
        val currentWallpaperUri = sharedPreferences.getString("current_wallpaper_uri", null)
        
        if (currentWallpaperUri != null) {
            // Load thumbnail
            Glide.with(this)
                .load(Uri.parse(currentWallpaperUri))
                .override(150, 150)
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
    
    private fun loadTimeRules() {
        timeRuleViewModel.timeRules.observe(viewLifecycleOwner) { rules ->
            timeRuleAdapter.updateRules(rules)
        }
    }
    
    private fun manageTimeRules() {
        val hasEnabledRules = timeRuleViewModel.getAllTimeRules().any { it.isEnabled }
        
        if (hasEnabledRules) {
            TimeRuleScheduler.schedulePeriodicCheck(requireContext())
            // Also trigger an immediate check to apply any currently active rule
            TimeRuleScheduler.triggerImmediateCheck(requireContext())
        } else {
            TimeRuleScheduler.cancelPeriodicCheck(requireContext())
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
        // Refresh premium UI (user might have just purchased)
        updateRulesPremiumUI()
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
    
    override fun onTimeRuleAdded(rule: TimeRule) {
        // Check if we're updating an existing rule or adding a new one
        val existingRules = timeRuleViewModel.getAllTimeRules()
        if (existingRules.any { it.id == rule.id }) {
            timeRuleViewModel.updateTimeRule(rule)
        } else {
            timeRuleViewModel.addTimeRule(rule)
        }
        manageTimeRules()  // Start scheduler if this is the first enabled rule
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}