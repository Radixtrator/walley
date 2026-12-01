package com.radixtrator.wall_e.ui

import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.snackbar.Snackbar
import com.radixtrator.wall_e.GeofenceManager
import com.radixtrator.wall_e.R
import com.radixtrator.wall_e.RulePriorityManager
import com.radixtrator.wall_e.TimeRuleScheduler
import com.radixtrator.wall_e.data.LocationRule
import com.radixtrator.wall_e.data.TimeRule
import com.radixtrator.wall_e.databinding.FragmentRulesBinding
import com.radixtrator.wall_e.permissions.LocationPermissionFlow
import com.radixtrator.wall_e.permissions.PermissionsManager

/** The Rules tab: time rules, location rules and which kind wins when both apply. */
class RulesFragment : Fragment(),
    AddLocationRuleDialogFragment.AddLocationRuleDialogListener,
    AddTimeRuleDialogFragment.AddTimeRuleDialogListener {

    private var _binding: FragmentRulesBinding? = null
    private val binding get() = _binding!!

    private lateinit var locationRuleAdapter: LocationRuleAdapter
    private lateinit var timeRuleAdapter: TimeRuleAdapter

    private val locationRuleViewModel: LocationRuleViewModel by activityViewModels {
        LocationRuleViewModelFactory(requireActivity().application)
    }

    private val timeRuleViewModel: TimeRuleViewModel by activityViewModels {
        TimeRuleViewModelFactory(requireActivity().application)
    }

    /**
     * Two-step location grant with the disclosure Play's location policy requires. Only ever
     * started from an explicit user action — enabling a rule or adding one — never on screen load.
     */
    private val locationPermissionFlow = LocationPermissionFlow(
        caller = this,
        activityProvider = { requireActivity() },
        // Access was just (re)granted: whatever was registered before may be gone, so re-add all.
        onGranted = {
            setupGeofences(forceReRegister = true)
            updateLocationPermissionBanner()
        },
        onDenied = { message -> showSnackbar(message) }
    )

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentRulesBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        timeRuleAdapter = TimeRuleAdapter(
            onToggleRule = { rule, isEnabled ->
                timeRuleViewModel.toggleTimeRule(rule.id, isEnabled)
                manageTimeRules()
            },
            onEditRule = { rule ->
                AddTimeRuleDialogFragment.newInstance(rule).show(childFragmentManager, "EditTimeRuleDialog")
            },
            onDeleteRule = { rule -> deleteTimeRule(rule) }
        )
        binding.timeRulesRecyclerView.apply {
            layoutManager = LinearLayoutManager(context)
            adapter = timeRuleAdapter
        }
        timeRuleViewModel.timeRules.observe(viewLifecycleOwner) { rules ->
            timeRuleAdapter.updateRules(rules)
            binding.timeRulesEmpty.visibility = if (rules.isEmpty()) View.VISIBLE else View.GONE
        }

        locationRuleAdapter = LocationRuleAdapter(
            onToggleRule = { rule, isEnabled ->
                locationRuleViewModel.toggleLocationRule(rule.id, isEnabled)
                manageLocationService(userInitiated = isEnabled)
            },
            onEditRule = { rule ->
                AddLocationRuleDialogFragment.newInstance(rule).show(childFragmentManager, "EditLocationRuleDialog")
            },
            onDeleteRule = { rule -> deleteLocationRule(rule) }
        )
        binding.locationRulesRecyclerView.apply {
            layoutManager = LinearLayoutManager(context)
            adapter = locationRuleAdapter
        }
        locationRuleViewModel.locationRules.observe(viewLifecycleOwner) { rules ->
            locationRuleAdapter.updateRules(rules)
            binding.locationRulesEmpty.visibility = if (rules.isEmpty()) View.VISIBLE else View.GONE
            updateLocationPermissionBanner()
        }
        binding.grantLocationButton.setOnClickListener { locationPermissionFlow.request() }

        // Geofences are re-armed in onResume (never prompting on screen load).
        manageTimeRules()

        setupAddRuleFab()
        setupRulePriority()

        // Shrink the FAB to an icon while scrolling down so it doesn't cover the last card.
        binding.rulesScroll.setOnScrollChangeListener { _, _, y, _, oldY ->
            if (y > oldY) binding.addRuleFab.shrink() else binding.addRuleFab.extend()
        }
    }

    private fun deleteTimeRule(rule: TimeRule) {
        val index = timeRuleViewModel.getAllTimeRules().indexOfFirst { it.id == rule.id }
        timeRuleViewModel.deleteTimeRule(rule.id)
        manageTimeRules()
        showSnackbar(getString(R.string.rule_deleted, rule.ruleName)) {
            timeRuleViewModel.addTimeRule(rule, index)
            manageTimeRules()
        }
    }

    private fun deleteLocationRule(rule: LocationRule) {
        val index = locationRuleViewModel.getAllLocationRules().indexOfFirst { it.id == rule.id }
        locationRuleViewModel.deleteLocationRule(rule.id)
        manageLocationService()
        showSnackbar(getString(R.string.rule_deleted, rule.locationName)) {
            locationRuleViewModel.addLocationRule(rule, index)
            manageLocationService()
        }
    }

    private fun showSnackbar(message: String, undo: (() -> Unit)? = null) {
        val binding = _binding ?: return
        Snackbar.make(binding.root, message, Snackbar.LENGTH_LONG)
            .setAnchorView(binding.addRuleFab)
            .apply { if (undo != null) setAction(R.string.undo) { undo() } }
            .show()
    }

    private fun setupAddRuleFab() {
        binding.addRuleFab.setOnClickListener { view ->
            val popup = PopupMenu(requireContext(), view)
            popup.menu.add(0, MENU_TIME_RULE, 0, R.string.rule_type_time)
                .setIcon(R.drawable.ic_schedule)
            popup.menu.add(0, MENU_LOCATION_RULE, 1, R.string.rule_type_location)
                .setIcon(R.drawable.ic_place)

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

    private fun setupRulePriority() {
        val binding = _binding ?: return
        binding.rulePriorityRadioGroup.setOnCheckedChangeListener(null)
        if (RulePriorityManager.getPriority(requireContext()) == RulePriorityManager.PRIORITY_LOCATION_FIRST) {
            binding.radioLocationFirst.isChecked = true
        } else {
            binding.radioTimeFirst.isChecked = true
        }
        binding.rulePriorityRadioGroup.setOnCheckedChangeListener { _, checkedId ->
            val priority = when (checkedId) {
                R.id.radio_time_first -> RulePriorityManager.PRIORITY_TIME_FIRST
                else -> RulePriorityManager.PRIORITY_LOCATION_FIRST
            }
            RulePriorityManager.setPriority(requireContext(), priority)
        }
    }

    private fun manageTimeRules() {
        if (timeRuleViewModel.getAllTimeRules().any { it.isEnabled }) {
            TimeRuleScheduler.schedulePeriodicCheck(requireContext())
            // Also trigger an immediate check to apply any currently active rule
            TimeRuleScheduler.triggerImmediateCheck(requireContext())
        } else {
            TimeRuleScheduler.cancelPeriodicCheck(requireContext())
        }
    }

    private fun setupGeofences(forceReRegister: Boolean = false) {
        val context = context ?: return
        GeofenceManager(context).setupGeofences(locationRuleViewModel.getAllLocationRules(), forceReRegister)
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
            GeofenceManager(requireContext()).removeAllGeofences()
        } else if (PermissionsManager.canRunLocationRules(requireContext())) {
            // Only changed geofences are touched, so this is safe to run on every resume.
            setupGeofences()
        } else {
            // Play services drops geofences without (precise, background) location access;
            // make sure they are all added again once access is back.
            GeofenceManager.forgetRegistered(requireContext())
            if (userInitiated) locationPermissionFlow.request()
            // Otherwise stay silent; the banner explains what is missing.
        }
        updateLocationPermissionBanner()
    }

    /**
     * Shows an inline prompt when rules are switched on but cannot run for want of permission,
     * so the feature never fails silently. "Approximate" location counts as missing: geofencing
     * needs precise location, and the banner's button walks the user through upgrading it.
     */
    private fun updateLocationPermissionBanner() {
        val binding = _binding ?: return
        val needsPermission = locationRuleViewModel.getAllLocationRules().any { it.isEnabled } &&
            !PermissionsManager.canRunLocationRules(requireContext())
        binding.locationPermissionBanner.visibility = if (needsPermission) View.VISIBLE else View.GONE
    }

    override fun onResume() {
        super.onResume()
        // The user may have changed permissions in system settings, or restored a backup.
        // Never prompts here; it only re-arms geofences if access now exists.
        manageLocationService()
        setupRulePriority()
    }

    override fun onLocationRuleAdded(rule: LocationRule) {
        if (locationRuleViewModel.getAllLocationRules().any { it.id == rule.id }) {
            locationRuleViewModel.updateLocationRule(rule)
        } else {
            locationRuleViewModel.addLocationRule(rule)
        }
        manageLocationService(userInitiated = true)  // May prompt: the user just added a rule
    }

    override fun onTimeRuleAdded(rule: TimeRule) {
        if (timeRuleViewModel.getAllTimeRules().any { it.id == rule.id }) {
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
