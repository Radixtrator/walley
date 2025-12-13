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
import com.google.android.material.switchmaterial.SwitchMaterial
import com.radixtrator.wall_e.MapActivity
import com.radixtrator.wall_e.R
import com.radixtrator.wall_e.data.Album
import com.radixtrator.wall_e.data.LocationRule

class AddLocationRuleDialogFragment : DialogFragment() {

    private val albumViewModel: AlbumViewModel by activityViewModels()
    private var selectedLatitude: Double = 0.0
    private var selectedLongitude: Double = 0.0

    interface AddLocationRuleDialogListener {
        fun onLocationRuleAdded(rule: LocationRule)
    }

    private val mapActivityResultLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            selectedLatitude = data?.getDoubleExtra("latitude", 0.0) ?: 0.0
            selectedLongitude = data?.getDoubleExtra("longitude", 0.0) ?: 0.0
            view?.findViewById<TextView>(R.id.selected_location_text_view)?.apply {
                text = "Lat: $selectedLatitude, Lng: $selectedLongitude"
                visibility = View.VISIBLE
            }
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        return activity?.let {
            val builder = AlertDialog.Builder(it)
            val inflater = requireActivity().layoutInflater
            val view = inflater.inflate(R.layout.dialog_add_location_rule, null)

            val locationNameEditText = view.findViewById<EditText>(R.id.location_name_edit_text)
            val triggerSwitch = view.findViewById<SwitchMaterial>(R.id.trigger_switch)
            val albumListView = view.findViewById<ListView>(R.id.album_list_view)
            val noAlbumsTextView = view.findViewById<TextView>(R.id.no_albums_text_view)
            val selectLocationButton = view.findViewById<Button>(R.id.select_location_button)

            var albums: List<Album> = emptyList()
            val selectedAlbumIds = mutableListOf<Long>()

            selectLocationButton.setOnClickListener {
                mapActivityResultLauncher.launch(Intent(context, MapActivity::class.java))
            }

            builder.setView(view)
                .setPositiveButton("Add") { _, _ ->
                    val locationName = locationNameEditText.text.toString()
                    val triggerOnArrive = triggerSwitch.isChecked

                    val newRule = LocationRule(System.currentTimeMillis(), locationName, selectedLatitude, selectedLongitude, triggerOnArrive, selectedAlbumIds)
                    (parentFragment as? AddLocationRuleDialogListener)?.onLocationRuleAdded(newRule)
                }
                .setNegativeButton("Cancel") { _, _ ->
                    dialog?.cancel()
                }

            val dialog = builder.create()

            dialog.setOnShowListener {
                val positiveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                albumViewModel.albums.observe(this) { albumList ->
                    albums = albumList
                    if (albumList.isEmpty()) {
                        albumListView.visibility = View.GONE
                        noAlbumsTextView.visibility = View.VISIBLE
                        positiveButton.isEnabled = false
                    } else {
                        albumListView.visibility = View.VISIBLE
                        noAlbumsTextView.visibility = View.GONE
                        positiveButton.isEnabled = true

                        val albumNames = albumList.map { it.name }
                        val adapter = ArrayAdapter(requireContext(), android.R.layout.simple_list_item_multiple_choice, albumNames)
                        albumListView.adapter = adapter

                        albumListView.setOnItemClickListener { _, _, position, _ ->
                            val albumId = albums[position].id
                            if (selectedAlbumIds.contains(albumId)) {
                                selectedAlbumIds.remove(albumId)
                            } else {
                                selectedAlbumIds.add(albumId)
                            }
                        }
                    }
                }
            }

            dialog
        } ?: throw IllegalStateException("Activity cannot be null")
    }
}