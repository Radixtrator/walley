package com.radixtrator.wall_e.ui

import android.app.Dialog
import android.app.TimePickerDialog
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.activityViewModels
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.textfield.TextInputEditText
import com.radixtrator.wall_e.R
import com.radixtrator.wall_e.data.Album
import com.radixtrator.wall_e.data.TimeRule

class AddTimeRuleDialogFragment : DialogFragment() {

    private val albumViewModel: AlbumViewModel by activityViewModels {
        AlbumViewModelFactory(requireActivity().application)
    }
    
    private var dialogView: View? = null
    private var addButton: Button? = null
    private var ruleNameEditText: TextInputEditText? = null
    private val selectedAlbumIds = mutableListOf<Long>()
    private var editingRule: TimeRule? = null
    
    // Time values (default: 6 AM to 12 PM)
    private var startHour = 6
    private var startMinute = 0
    private var endHour = 12
    private var endMinute = 0

    companion object {
        private const val ARG_EDITING_RULE = "editing_rule"
        
        fun newInstance(rule: TimeRule? = null): AddTimeRuleDialogFragment {
            val fragment = AddTimeRuleDialogFragment()
            if (rule != null) {
                val args = Bundle()
                args.putSerializable(ARG_EDITING_RULE, rule)
                fragment.arguments = args
            }
            return fragment
        }
    }

    interface AddTimeRuleDialogListener {
        fun onTimeRuleAdded(rule: TimeRule)
    }
    
    private fun updateAddButtonState() {
        addButton?.isEnabled = (ruleNameEditText?.text?.toString()?.isNotEmpty() == true) &&
                               selectedAlbumIds.isNotEmpty() &&
                               getSelectedDays().isNotEmpty()
    }
    
    private fun formatTime(hour: Int, minute: Int): String = requireContext().formatClock(hour, minute)

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        // Get the rule being edited, if any
        editingRule = arguments?.getSerializable(ARG_EDITING_RULE) as? TimeRule
        
        val builder = com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
        val inflater = requireActivity().layoutInflater
        val view = inflater.inflate(R.layout.dialog_add_time_rule, null)
        dialogView = view

        ruleNameEditText = view.findViewById(R.id.rule_name_edit_text)
        val startTimeButton = view.findViewById<Button>(R.id.start_time_button)
        val endTimeButton = view.findViewById<Button>(R.id.end_time_button)
        val albumListView = view.findViewById<ListView>(R.id.album_list_view)
        val noAlbumsTextView = view.findViewById<TextView>(R.id.no_albums_text_view)
        
        // Day chips
        val chipSunday = view.findViewById<Chip>(R.id.chip_sunday)
        val chipMonday = view.findViewById<Chip>(R.id.chip_monday)
        val chipTuesday = view.findViewById<Chip>(R.id.chip_tuesday)
        val chipWednesday = view.findViewById<Chip>(R.id.chip_wednesday)
        val chipThursday = view.findViewById<Chip>(R.id.chip_thursday)
        val chipFriday = view.findViewById<Chip>(R.id.chip_friday)
        val chipSaturday = view.findViewById<Chip>(R.id.chip_saturday)
        
        // Quick select buttons
        val selectAllButton = view.findViewById<Button>(R.id.select_all_days_button)
        val selectWeekdaysButton = view.findViewById<Button>(R.id.select_weekdays_button)
        val selectWeekendsButton = view.findViewById<Button>(R.id.select_weekends_button)
        
        // Pre-populate fields if editing
        editingRule?.let { rule ->
            ruleNameEditText?.setText(rule.ruleName)
            startHour = rule.startHour
            startMinute = rule.startMinute
            endHour = rule.endHour
            endMinute = rule.endMinute
            selectedAlbumIds.addAll(rule.albumIds)
            
            // Set day chips
            chipSunday.isChecked = 1 in rule.daysOfWeek
            chipMonday.isChecked = 2 in rule.daysOfWeek
            chipTuesday.isChecked = 3 in rule.daysOfWeek
            chipWednesday.isChecked = 4 in rule.daysOfWeek
            chipThursday.isChecked = 5 in rule.daysOfWeek
            chipFriday.isChecked = 6 in rule.daysOfWeek
            chipSaturday.isChecked = 7 in rule.daysOfWeek
        }
        
        // Update time button texts
        startTimeButton.text = formatTime(startHour, startMinute)
        endTimeButton.text = formatTime(endHour, endMinute)
        
        // Time picker click handlers
        startTimeButton.setOnClickListener {
            TimePickerDialog(requireContext(), { _, hourOfDay, minute ->
                startHour = hourOfDay
                startMinute = minute
                startTimeButton.text = formatTime(startHour, startMinute)
            }, startHour, startMinute, android.text.format.DateFormat.is24HourFormat(requireContext())).show()
        }
        
        endTimeButton.setOnClickListener {
            TimePickerDialog(requireContext(), { _, hourOfDay, minute ->
                endHour = hourOfDay
                endMinute = minute
                endTimeButton.text = formatTime(endHour, endMinute)
            }, endHour, endMinute, android.text.format.DateFormat.is24HourFormat(requireContext())).show()
        }
        
        // Quick select button handlers
        selectAllButton.setOnClickListener {
            chipSunday.isChecked = true
            chipMonday.isChecked = true
            chipTuesday.isChecked = true
            chipWednesday.isChecked = true
            chipThursday.isChecked = true
            chipFriday.isChecked = true
            chipSaturday.isChecked = true
            updateAddButtonState()
        }
        
        selectWeekdaysButton.setOnClickListener {
            chipSunday.isChecked = false
            chipMonday.isChecked = true
            chipTuesday.isChecked = true
            chipWednesday.isChecked = true
            chipThursday.isChecked = true
            chipFriday.isChecked = true
            chipSaturday.isChecked = false
            updateAddButtonState()
        }
        
        selectWeekendsButton.setOnClickListener {
            chipSunday.isChecked = true
            chipMonday.isChecked = false
            chipTuesday.isChecked = false
            chipWednesday.isChecked = false
            chipThursday.isChecked = false
            chipFriday.isChecked = false
            chipSaturday.isChecked = true
            updateAddButtonState()
        }
        
        // Day chip change listeners
        val chipChangeListener = { updateAddButtonState() }
        chipSunday.setOnCheckedChangeListener { _, _ -> chipChangeListener() }
        chipMonday.setOnCheckedChangeListener { _, _ -> chipChangeListener() }
        chipTuesday.setOnCheckedChangeListener { _, _ -> chipChangeListener() }
        chipWednesday.setOnCheckedChangeListener { _, _ -> chipChangeListener() }
        chipThursday.setOnCheckedChangeListener { _, _ -> chipChangeListener() }
        chipFriday.setOnCheckedChangeListener { _, _ -> chipChangeListener() }
        chipSaturday.setOnCheckedChangeListener { _, _ -> chipChangeListener() }

        // Set up albums list
        var albums: List<Album> = emptyList()

        builder.setView(view)
            .setTitle(if (editingRule != null) R.string.edit_time_rule else R.string.new_time_rule)
            .setPositiveButton(if (editingRule != null) "Save" else "Add") { _, _ ->
                val ruleName = ruleNameEditText?.text.toString()
                val selectedDays = getSelectedDays()

                if (ruleName.isNotEmpty() && selectedAlbumIds.isNotEmpty() && selectedDays.isNotEmpty()) {
                    val rule = TimeRule(
                        id = editingRule?.id ?: System.currentTimeMillis(),
                        ruleName = ruleName,
                        startHour = startHour,
                        startMinute = startMinute,
                        endHour = endHour,
                        endMinute = endMinute,
                        daysOfWeek = selectedDays,
                        albumIds = selectedAlbumIds.toList(),
                        isEnabled = editingRule?.isEnabled ?: true
                    )
                    
                    (parentFragment as? AddTimeRuleDialogListener)?.onTimeRuleAdded(rule)
                }
            }
            .setNegativeButton("Cancel", null)

        val dialog = builder.create()
        
        dialog.setOnShowListener {
            addButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            updateAddButtonState()
            
            // Text change listener for rule name
            ruleNameEditText?.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    updateAddButtonState()
                }
            })
        }
        
        // Observe albums
        albumViewModel.albums.observe(this) { albumList ->
            albums = albumList ?: emptyList()
            
            if (albums.isEmpty()) {
                albumListView.visibility = View.GONE
                noAlbumsTextView.visibility = View.VISIBLE
            } else {
                albumListView.visibility = View.VISIBLE
                noAlbumsTextView.visibility = View.GONE
                
                val adapter = ArrayAdapter(
                    requireContext(),
                    android.R.layout.simple_list_item_multiple_choice,
                    albums.map { it.name }
                )
                albumListView.adapter = adapter
                
                // Pre-select albums if editing
                albums.forEachIndexed { index, album ->
                    if (album.id in selectedAlbumIds) {
                        albumListView.setItemChecked(index, true)
                    }
                }
                
                albumListView.setOnItemClickListener { _, _, position, _ ->
                    val album = albums[position]
                    if (albumListView.isItemChecked(position)) {
                        if (album.id !in selectedAlbumIds) {
                            selectedAlbumIds.add(album.id)
                        }
                    } else {
                        selectedAlbumIds.remove(album.id)
                    }
                    updateAddButtonState()
                }
            }
        }

        return dialog
    }
    
    private fun getSelectedDays(): List<Int> {
        val days = mutableListOf<Int>()
        dialogView?.let { view ->
            if (view.findViewById<Chip>(R.id.chip_sunday).isChecked) days.add(1)
            if (view.findViewById<Chip>(R.id.chip_monday).isChecked) days.add(2)
            if (view.findViewById<Chip>(R.id.chip_tuesday).isChecked) days.add(3)
            if (view.findViewById<Chip>(R.id.chip_wednesday).isChecked) days.add(4)
            if (view.findViewById<Chip>(R.id.chip_thursday).isChecked) days.add(5)
            if (view.findViewById<Chip>(R.id.chip_friday).isChecked) days.add(6)
            if (view.findViewById<Chip>(R.id.chip_saturday).isChecked) days.add(7)
        }
        return days
    }
}
