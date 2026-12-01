package com.radixtrator.wall_e.ui

import android.app.Dialog
import android.content.DialogInterface
import android.os.Bundle
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.DialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.radixtrator.wall_e.R

class AddAlbumDialogFragment : DialogFragment() {

    interface AddAlbumDialogListener {
        fun onAlbumAdded(albumName: String)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val view = requireActivity().layoutInflater.inflate(R.layout.dialog_add_album, null)
        val nameInput = view.findViewById<EditText>(R.id.album_name_edit_text)

        fun submit() {
            val name = nameInput.text.toString().trim()
            if (name.isNotEmpty()) (activity as? AddAlbumDialogListener)?.onAlbumAdded(name)
        }

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.new_album)
            .setView(view)
            .setPositiveButton(R.string.create) { _, _ -> submit() }
            .setNegativeButton(R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            // A blank name can't be created, so the button stays off until there is one.
            val createButton = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
            createButton.isEnabled = !nameInput.text.isNullOrBlank()
            nameInput.doAfterTextChanged { createButton.isEnabled = !it.isNullOrBlank() }
            nameInput.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE && createButton.isEnabled) {
                    submit()
                    dismiss()
                }
                true
            }
            nameInput.requestFocus()
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        return dialog
    }
}
