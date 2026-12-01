package com.radixtrator.wall_e.ui

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.activityViewModels
import com.google.android.material.materialswitch.MaterialSwitch
import com.radixtrator.wall_e.MapActivity
import com.radixtrator.wall_e.R
import com.radixtrator.wall_e.data.Album
import com.radixtrator.wall_e.data.LocationRule

class AddLocationRuleDialogFragment : DialogFragment() {

    private val albumViewModel: AlbumViewModel by activityViewModels {
        AlbumViewModelFactory(requireActivity().application)
    }
    private var selectedLatitude: Double = 0.0
    private var selectedLongitude: Double = 0.0
    private var selectedRadiusMeters: Float = 100f
    private var dialogView: View? = null
    private var addButton: Button? = null
    private var locationNameEditText: EditText? = null
    private val selectedAlbumIds = mutableListOf<Long>()
    private var editingRule: LocationRule? = null

    companion object {
        private const val ARG_EDITING_RULE = "editing_rule"
        private const val STATE_NAME = "state_name"
        private const val STATE_LATITUDE = "state_latitude"
        private const val STATE_HAS_LOCATION = "state_has_location"
        private const val STATE_LONGITUDE = "state_longitude"
        private const val STATE_RADIUS = "state_radius"
        private const val STATE_ALBUM_IDS = "state_album_ids"
        private const val STATE_TRIGGER_ON_ARRIVE = "state_trigger_on_arrive"
        
        fun newInstance(rule: LocationRule? = null): AddLocationRuleDialogFragment {
            val fragment = AddLocationRuleDialogFragment()
            if (rule != null) {
                val args = Bundle()
                args.putSerializable(ARG_EDITING_RULE, rule)
                fragment.arguments = args
            }
            return fragment
        }
    }

    interface AddLocationRuleDialogListener {
        fun onLocationRuleAdded(rule: LocationRule)
    }
    
    private fun updateAddButtonState() {
        addButton?.isEnabled = (locationNameEditText?.text?.toString()?.isNotEmpty() == true) &&
                               hasLocation &&
                               selectedAlbumIds.isNotEmpty()
    }

    /** Set once a spot has been picked or loaded; (0,0) is a valid place, not "unset". */
    private var hasLocation = false

    private fun showSelectedLocation(view: View?) {
        view?.findViewById<TextView>(R.id.selected_location_text_view)?.apply {
            text = getString(R.string.rule_location_selected, context.formatRadius(selectedRadiusMeters))
            visibility = View.VISIBLE
        }
    }

    private fun applyTriggerLabels(triggerSwitch: MaterialSwitch, description: TextView) {
        if (triggerSwitch.isChecked) {
            triggerSwitch.setText(R.string.rule_when_arriving)
            description.setText(R.string.rule_arrive_description)
        } else {
            triggerSwitch.setText(R.string.rule_when_leaving)
            description.setText(R.string.rule_leave_description)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_NAME, locationNameEditText?.text?.toString().orEmpty())
        outState.putBoolean(STATE_HAS_LOCATION, hasLocation)
        outState.putDouble(STATE_LATITUDE, selectedLatitude)
        outState.putDouble(STATE_LONGITUDE, selectedLongitude)
        outState.putFloat(STATE_RADIUS, selectedRadiusMeters)
        outState.putLongArray(STATE_ALBUM_IDS, selectedAlbumIds.toLongArray())
        dialogView?.findViewById<MaterialSwitch>(R.id.trigger_switch)?.let {
            outState.putBoolean(STATE_TRIGGER_ON_ARRIVE, it.isChecked)
        }
    }

    private val mapActivityResultLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            hasLocation = true
            selectedLatitude = data?.getDoubleExtra("latitude", 0.0) ?: 0.0
            selectedLongitude = data?.getDoubleExtra("longitude", 0.0) ?: 0.0
            selectedRadiusMeters = data?.getFloatExtra("radius", 100f) ?: 100f
            
            showSelectedLocation(dialogView)
            updateAddButtonState()
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        // Get the rule being edited, if any
        editingRule = arguments?.getSerializable(ARG_EDITING_RULE) as? LocationRule
        
        val builder = com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
        val inflater = requireActivity().layoutInflater
        val view = inflater.inflate(R.layout.dialog_add_location_rule, null)
        dialogView = view // Store reference for use in mapActivityResultLauncher

        locationNameEditText = view.findViewById<EditText>(R.id.location_name_edit_text)
        val triggerSwitch = view.findViewById<MaterialSwitch>(R.id.trigger_switch)
        val triggerDescription = view.findViewById<TextView>(R.id.trigger_description)
        val albumListView = view.findViewById<ListView>(R.id.album_list_view)
        val noAlbumsTextView = view.findViewById<TextView>(R.id.no_albums_text_view)
        val selectLocationButton = view.findViewById<Button>(R.id.select_location_button)
        
        // Restore what the user had entered before a configuration change; otherwise
        // pre-populate from the rule being edited, if any.
        if (savedInstanceState != null) {
            locationNameEditText?.setText(savedInstanceState.getString(STATE_NAME, ""))
            hasLocation = savedInstanceState.getBoolean(STATE_HAS_LOCATION, false)
            selectedLatitude = savedInstanceState.getDouble(STATE_LATITUDE, 0.0)
            selectedLongitude = savedInstanceState.getDouble(STATE_LONGITUDE, 0.0)
            selectedRadiusMeters = savedInstanceState.getFloat(STATE_RADIUS, 100f)
            selectedAlbumIds.clear()
            savedInstanceState.getLongArray(STATE_ALBUM_IDS)?.let { selectedAlbumIds.addAll(it.toList()) }
            triggerSwitch.isChecked = savedInstanceState.getBoolean(STATE_TRIGGER_ON_ARRIVE, true)
        } else editingRule?.let { rule ->
            locationNameEditText?.setText(rule.locationName)
            hasLocation = true
            selectedLatitude = rule.latitude
            selectedLongitude = rule.longitude
            selectedRadiusMeters = rule.radiusMeters
            selectedAlbumIds.addAll(rule.albumIds)
            triggerSwitch.isChecked = rule.triggerOnArrive
        }
        if (hasLocation) showSelectedLocation(view)

        // Set up trigger switch with dynamic labels
        applyTriggerLabels(triggerSwitch, triggerDescription)
        triggerSwitch.setOnCheckedChangeListener { _, _ ->
            applyTriggerLabels(triggerSwitch, triggerDescription)
        }

        var albums: List<Album> = emptyList()

        selectLocationButton.setOnClickListener {
            val mapIntent = Intent(context, MapActivity::class.java)
            if (hasLocation) {
                mapIntent.putExtra(MapActivity.EXTRA_LATITUDE, selectedLatitude)
                    .putExtra(MapActivity.EXTRA_LONGITUDE, selectedLongitude)
                    .putExtra(MapActivity.EXTRA_RADIUS, selectedRadiusMeters)
            }
            mapActivityResultLauncher.launch(mapIntent)
        }

        builder.setView(view)
            .setTitle(if (editingRule != null) R.string.edit_location_rule else R.string.new_location_rule)
            .setPositiveButton(if (editingRule != null) R.string.save else R.string.add) { _, _ ->
                val locationName = locationNameEditText?.text.toString()
                val triggerOnArrive = triggerSwitch.isChecked

                if (locationName.isNotEmpty() && selectedAlbumIds.isNotEmpty() && hasLocation) {
                    val rule = LocationRule(
                        id = editingRule?.id ?: System.currentTimeMillis(),
                        locationName = locationName,
                        latitude = selectedLatitude,
                        longitude = selectedLongitude,
                        triggerOnArrive = triggerOnArrive,
                        albumIds = selectedAlbumIds.toList(),
                        radiusMeters = selectedRadiusMeters,
                        isEnabled = editingRule?.isEnabled ?: true
                    )
                    // Use parentFragment to get the SettingsFragment (since this is shown via childFragmentManager)
                    val listener = parentFragment as? AddLocationRuleDialogListener
                    listener?.onLocationRuleAdded(rule)
                }
            }
            .setNegativeButton(R.string.cancel) { _, _ ->
                dialog?.cancel()
            }

        val dialog = builder.create()

        dialog.setOnShowListener {
            addButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            
            // Initially disable the button
            addButton?.isEnabled = false
            
            // Monitor text changes
            locationNameEditText?.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    updateAddButtonState()
                }
            })
            
            albumViewModel.albums.observe(this) { albumList ->
                albums = albumList
                if (albumList.isEmpty()) {
                    albumListView.visibility = View.GONE
                    noAlbumsTextView.visibility = View.VISIBLE
                    updateAddButtonState()
                } else {
                    albumListView.visibility = View.VISIBLE
                    noAlbumsTextView.visibility = View.GONE

                    val albumNames = albumList.map { it.name }
                    val adapter = ArrayAdapter(requireContext(), android.R.layout.simple_list_item_multiple_choice, albumNames)
                    albumListView.adapter = adapter
                    
                    // Re-check the current selection (pre-filled from the rule when editing).
                    // Drop ids of albums that no longer exist so they can't satisfy validation.
                    selectedAlbumIds.retainAll { id -> albumList.any { it.id == id } }
                    albumList.forEachIndexed { index, album ->
                        albumListView.setItemChecked(index, selectedAlbumIds.contains(album.id))
                    }

                    albumListView.setOnItemClickListener { _, _, position, _ ->
                        val albumId = albums[position].id
                        if (selectedAlbumIds.contains(albumId)) {
                            selectedAlbumIds.remove(albumId)
                        } else {
                            selectedAlbumIds.add(albumId)
                        }
                        updateAddButtonState()
                    }
                }
                // Editing starts with a complete rule, so Save must be enabled right away.
                updateAddButtonState()
            }
        }

        return dialog
    }
}