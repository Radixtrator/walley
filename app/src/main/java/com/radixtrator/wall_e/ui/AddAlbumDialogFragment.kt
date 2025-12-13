package com.radixtrator.wall_e.ui

import android.app.Dialog
import android.os.Bundle
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import com.radixtrator.wall_e.R

class AddAlbumDialogFragment : DialogFragment() {

    interface AddAlbumDialogListener {
        fun onAlbumAdded(albumName: String)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        return activity?.let {
            val builder = AlertDialog.Builder(it)
            val inflater = requireActivity().layoutInflater
            val view = inflater.inflate(R.layout.dialog_add_album, null)
            val albumNameEditText = view.findViewById<EditText>(R.id.album_name_edit_text)

            builder.setView(view)
                .setPositiveButton("Add") { _, _ ->
                    val albumName = albumNameEditText.text.toString()
                    (activity as? AddAlbumDialogListener)?.onAlbumAdded(albumName)
                }
                .setNegativeButton("Cancel") { _, _ ->
                    dialog?.cancel()
                }
            builder.create()
        } ?: throw IllegalStateException("Activity cannot be null")
    }
}