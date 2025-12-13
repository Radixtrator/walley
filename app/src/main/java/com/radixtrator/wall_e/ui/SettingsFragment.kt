package com.radixtrator.wall_e.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import com.radixtrator.wall_e.LocationRuleService
import com.radixtrator.wall_e.R
import com.radixtrator.wall_e.data.LocationRule
import com.radixtrator.wall_e.databinding.FragmentSettingsBinding

class SettingsFragment : Fragment(), AddLocationRuleDialogFragment.AddLocationRuleDialogListener {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private lateinit var locationRuleAdapter: LocationRuleAdapter

    private val requestPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
        if (permissions[Manifest.permission.POST_NOTIFICATIONS] == true && permissions[Manifest.permission.ACCESS_BACKGROUND_LOCATION] == true) {
            startLocationService()
        } else {
            // Handle permission denial
            binding.enableLocationRulesSwitch.isChecked = false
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

        // Time-based rule setup
        binding.randomOrderSwitch.setOnCheckedChangeListener { _, isChecked -> saveSettings() }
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
        binding.enableLocationRulesSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) {
                checkPermissionsAndStartService()
            } else {
                stopLocationService()
            }
        }

        locationRuleAdapter = LocationRuleAdapter()
        binding.locationRulesRecyclerView.apply {
            layoutManager = LinearLayoutManager(context)
            adapter = locationRuleAdapter
        }
        binding.addLocationRuleButton.setOnClickListener {
            AddLocationRuleDialogFragment().show(childFragmentManager, "AddLocationRuleDialog")
        }
        loadLocationRules()
    }

    private fun saveSettings() {
        val intervalValue = binding.intervalValueEditText.text.toString().toIntOrNull() ?: 0
        val intervalUnitPosition = binding.intervalUnitSpinner.selectedItemPosition
        val isRandom = binding.randomOrderSwitch.isChecked
        
        // Save to SharedPreferences
        val sharedPreferences = requireContext().getSharedPreferences("wallpaper_settings", android.content.Context.MODE_PRIVATE)
        sharedPreferences.edit().apply {
            putInt("interval_value", intervalValue)
            putInt("interval_unit", intervalUnitPosition) // 0=seconds, 1=minutes, 2=hours
            putBoolean("random_order", isRandom)
            apply()
        }
    }

    private fun loadSettings() {
        val sharedPreferences = requireContext().getSharedPreferences("wallpaper_settings", android.content.Context.MODE_PRIVATE)
        val intervalValue = sharedPreferences.getInt("interval_value", 5)
        val intervalUnit = sharedPreferences.getInt("interval_unit", 1) // Default to minutes
        val isRandom = sharedPreferences.getBoolean("random_order", false)
        
        binding.intervalValueEditText.setText(intervalValue.toString())
        binding.intervalUnitSpinner.setSelection(intervalUnit)
        binding.randomOrderSwitch.isChecked = isRandom
    }

    private fun loadLocationRules() {
        // TODO: Load persisted rules
        locationRuleAdapter.updateRules(emptyList())
    }

    private fun checkPermissionsAndStartService() {
        val permissionsToRequest = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }

        if (permissionsToRequest.isNotEmpty()) {
            requestPermissionLauncher.launch(permissionsToRequest.toTypedArray())
        } else {
            startLocationService()
        }
    }

    private fun startLocationService() {
        val intent = Intent(context, LocationRuleService::class.java)
        context?.startService(intent)
    }

    private fun stopLocationService() {
        val intent = Intent(context, LocationRuleService::class.java)
        context?.stopService(intent)
    }

    override fun onLocationRuleAdded(rule: LocationRule) {
        locationRuleAdapter.addRule(rule)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}