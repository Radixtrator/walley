package com.radixtrator.wall_e.ui

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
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
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.bumptech.glide.Glide
import com.google.android.material.snackbar.Snackbar
import com.radixtrator.wall_e.AboutActivity
import com.radixtrator.wall_e.BackupManager
import com.radixtrator.wall_e.GeofenceManager
import com.radixtrator.wall_e.MyWallpaperService
import com.radixtrator.wall_e.R
import com.radixtrator.wall_e.RulePriorityManager
import com.radixtrator.wall_e.TimeRuleScheduler
import com.radixtrator.wall_e.OnboardingActivity
import com.radixtrator.wall_e.data.LocationRule
import com.radixtrator.wall_e.data.TimeRule
import com.radixtrator.wall_e.databinding.FragmentSettingsBinding
import com.radixtrator.wall_e.permissions.LocationPermissionFlow
import com.radixtrator.wall_e.permissions.PermissionsManager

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

    /**
     * Two-step location grant with the disclosure Play's location policy requires. Only ever
     * started from an explicit user action — enabling a rule or adding one — never on screen load.
     */
    private val locationPermissionFlow = LocationPermissionFlow(
        caller = this,
        activityProvider = { requireActivity() },
        onGranted = { setupGeofences() },
        onDenied = { message ->
            view?.let { Snackbar.make(it, message, Snackbar.LENGTH_LONG).show() }
        }
    )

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
                manageLocationService(userInitiated = isEnabled)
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
        binding.grantLocationButton.setOnClickListener { locationPermissionFlow.request() }
        loadLocationRules()

        // Re-register geofences if permission already exists; never prompts on screen load.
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
            popup.menu.add(0, MENU_TIME_RULE, 0, R.string.rule_type_time)
                .setIcon(android.R.drawable.ic_menu_recent_history)
            popup.menu.add(0, MENU_LOCATION_RULE, 1, R.string.rule_type_location)
                .setIcon(android.R.drawable.ic_menu_mylocation)

            // Public API since Android 10. The old reflection into PopupMenu.mPopup hit the
            // restricted non-SDK list, so it was one platform update away from throwing.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                popup.setForceShowIcon(true)
            }

            popup.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    MENU_TIME_RULE -> {
                        AddTimeRuleDialogFragment().show(childFragmentManager, "AddTimeRuleDialog")
                        true
                    }
                    MENU_LOCATION_RULE -> {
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
            }

            override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                return when (menuItem.itemId) {
                    R.id.action_backup -> {
                        performBackup()
                        true
                    }
                    R.id.action_restore -> {
                        AlertDialog.Builder(requireContext())
                            .setTitle(R.string.restore_backup_title)
                            .setMessage(R.string.restore_backup_body)
                            .setPositiveButton(R.string.restore_backup_confirm) { _, _ ->
                                restoreFilePicker.launch("application/json")
                            }
                            .setNegativeButton(R.string.cancel, null)
                            .show()
                        true
                    }
                    R.id.action_onboarding -> {
                        // Reset onboarding and show it again
                        OnboardingActivity.resetOnboarding(requireContext())
                        startActivity(OnboardingActivity.replayIntent(requireContext()))
                        true
                    }
                    R.id.action_about -> {
                        startActivity(Intent(requireContext(), AboutActivity::class.java))
                        true
                    }
                    else -> false
                }
            }
        }, viewLifecycleOwner, Lifecycle.State.RESUMED)
    }
    
    private fun setupCollapsibleRulesSection() {
        var isExpanded = false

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
            binding.currentWallpaperInfo.text = getString(R.string.no_wallpaper_set)
            binding.lastSwitchTime.text = getString(R.string.last_switched_never)
            binding.goToCurrentButton.isEnabled = false
        }
    }
    
    private fun updateLastSwitchTime() {
        val sharedPreferences = requireContext().getSharedPreferences("wallpaper_settings", android.content.Context.MODE_PRIVATE)
        val lastSwitchTime = sharedPreferences.getLong("last_switch_time", 0)
        
        if (lastSwitchTime > 0) {
            val elapsed = System.currentTimeMillis() - lastSwitchTime
            val timeAgo = formatTimeAgo(elapsed)
            binding.lastSwitchTime.text = getString(R.string.last_switched, timeAgo)
        } else {
            binding.lastSwitchTime.text = getString(R.string.last_switched_never)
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

    private fun setupGeofences() {
        val geofenceManager = GeofenceManager(requireContext())
        val rules = locationRuleViewModel.getAllLocationRules()
        geofenceManager.setupGeofences(rules)
    }

    private fun removeGeofences() {
        GeofenceManager(requireContext()).removeAllGeofences()
    }

    /**
     * Reconciles geofences with the current rules.
     *
     * [userInitiated] separates the two reasons this runs. A screen becoming visible must never
     * pop a permission dialog, so it only re-registers geofences when permission already exists.
     * A tap that enables or adds a rule may ask.
     */
    private fun manageLocationService(userInitiated: Boolean = false) {
        val hasEnabledRules = locationRuleViewModel.getAllLocationRules().any { it.isEnabled }

        if (!hasEnabledRules) {
            removeGeofences()
            updateLocationPermissionBanner()
            return
        }

        when {
            PermissionsManager.canRunLocationRules(requireContext()) -> setupGeofences()
            userInitiated -> locationPermissionFlow.request()
            // Otherwise stay silent; the banner explains what is missing.
        }
        updateLocationPermissionBanner()
    }

    /**
     * Shows an inline prompt when rules are switched on but cannot run for want of permission,
     * so the feature never fails silently.
     */
    private fun updateLocationPermissionBanner() {
        val binding = _binding ?: return
        val hasEnabledRules = locationRuleViewModel.getAllLocationRules().any { it.isEnabled }
        val needsPermission = hasEnabledRules &&
            !PermissionsManager.canRunLocationRules(requireContext())

        binding.locationPermissionBanner.visibility =
            if (needsPermission) View.VISIBLE else View.GONE
    }

    override fun onResume() {
        super.onResume()
        // Refresh current wallpaper banner when returning to settings
        setupCurrentWallpaperBanner()
        // Check if wallpaper is set
        checkWallpaper()
        // The user may have changed permissions in system settings while we were away.
        updateLocationPermissionBanner()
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
        manageLocationService(userInitiated = true)  // May prompt: the user just added a rule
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

    companion object {
        private const val MENU_TIME_RULE = 1
        private const val MENU_LOCATION_RULE = 2
    }
}
