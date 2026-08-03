package com.radixtrator.wall_e.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.recyclerview.widget.GridLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.radixtrator.wall_e.R
import com.radixtrator.wall_e.databinding.FragmentAlbumDetailBinding

class AlbumDetailFragment : Fragment() {

    private var _binding: FragmentAlbumDetailBinding? = null
    private val binding get() = _binding!!

    private val albumViewModel: AlbumViewModel by activityViewModels {
        AlbumViewModelFactory(requireActivity().application)
    }
    
    private lateinit var imageAdapter: ImageAdapter
    private var albumId: Long = -1

    companion object {
        private const val TAG = "AlbumDetailFragment"
        private const val ARG_ALBUM_ID = "album_id"
        private val IMAGE_MIME_TYPES = arrayOf("image/*")

        fun newInstance(albumId: Long): AlbumDetailFragment {
            Log.d(TAG, "Creating new instance with albumId: $albumId")
            return AlbumDetailFragment().apply {
                arguments = Bundle().apply {
                    putLong(ARG_ALBUM_ID, albumId)
                }
            }
        }
    }

    // Single image picker.
    //
    // OpenDocument, not GetContent: only ACTION_OPEN_DOCUMENT hands back a URI that survives
    // takePersistableUriPermission. GetContent URIs are revoked as soon as the process dies,
    // so the wallpaper would go blank after a reboot — and taking a persistable grant on one
    // throws SecurityException outright.
    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { persistAndAdd(listOf(it)) }
    }

    // Multiple images picker
    private val pickMultipleImagesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        persistAndAdd(uris)
    }

    /**
     * Takes a long-lived read grant on each picked image before storing it. Anything the system
     * refuses to persist is dropped rather than saved as a URI that will fail to load later.
     */
    private fun persistAndAdd(uris: List<Uri>) {
        if (uris.isEmpty()) return

        val persisted = uris.filter { uri ->
            try {
                requireContext().contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
                true
            } catch (e: SecurityException) {
                Log.w(TAG, "Could not persist access to $uri", e)
                false
            }
        }

        if (persisted.isEmpty()) {
            Toast.makeText(context, R.string.album_images_not_persistable, Toast.LENGTH_LONG).show()
            return
        }

        albumViewModel.addImagesToAlbum(albumId, persisted.map { it.toString() })

        val skipped = uris.size - persisted.size
        if (skipped > 0) {
            Toast.makeText(
                context,
                getString(R.string.album_images_partially_added, persisted.size, skipped),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    // Folder picker
    private val pickFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        uri?.let { folderUri ->
            try {
                requireContext().contentResolver.takePersistableUriPermission(
                    folderUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
                // Save folder URI for future refreshes
                albumViewModel.setAlbumFolderUri(albumId, folderUri.toString())
                loadImagesFromFolder(folderUri)
            } catch (e: SecurityException) {
                e.printStackTrace()
                Toast.makeText(context, "Failed to access folder", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        albumId = arguments?.getLong(ARG_ALBUM_ID) ?: -1
        Log.d(TAG, "onCreate: albumId = $albumId")
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        Log.d(TAG, "onCreateView called")
        _binding = FragmentAlbumDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        Log.d(TAG, "onViewCreated called")

        try {
            setupRecyclerView()
            setupObservers()
            setupClickListeners()
        } catch (e: Exception) {
            Log.e(TAG, "Error in onViewCreated", e)
            Toast.makeText(context, "Error loading album: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun setupRecyclerView() {
        imageAdapter = ImageAdapter { imageUri ->
            showDeleteConfirmation(imageUri)
        }
        
        binding.imagesRecyclerView.apply {
            layoutManager = GridLayoutManager(context, 3)
            adapter = imageAdapter
        }
    }

    private fun setupObservers() {
        albumViewModel.albums.observe(viewLifecycleOwner) { albums ->
            val album = albums?.find { it.id == albumId }
            if (album != null) {
                binding.albumNameTitle.text = album.name
                imageAdapter.updateImages(album.imageUris)
                updateEmptyState(album.imageUris.isEmpty())
            } else {
                // Album not found, show error and go back
                Toast.makeText(context, "Album not found", Toast.LENGTH_SHORT).show()
                parentFragmentManager.popBackStack()
            }
        }
    }
    
    private fun updateEmptyState(isEmpty: Boolean) {
        binding.emptyState.visibility = if (isEmpty) View.VISIBLE else View.GONE
        binding.imagesRecyclerView.visibility = if (isEmpty) View.GONE else View.VISIBLE
        // Hide FAB when showing empty state (button in empty state serves same purpose)
        binding.addImagesFab.visibility = if (isEmpty) View.GONE else View.VISIBLE
    }

    private fun setupClickListeners() {
        binding.addImagesFab.setOnClickListener {
            showImageSourceDialog()
        }

        binding.addFirstImagesButton.setOnClickListener {
            showImageSourceDialog()
        }
        
        binding.albumNameTitle.setOnClickListener {
            showRenameDialog()
        }
        
        binding.refreshAlbumButton.setOnClickListener {
            refreshAlbum()
        }
    }

    /**
     * No runtime permission is needed here. The Storage Access Framework grants access to
     * exactly the files the user picks, which is both less intrusive and avoids declaring a
     * broad media permission that Play requires a separate justification for.
     */
    private fun showImageSourceDialog() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.album_add_images)
            .setItems(R.array.image_source_options) { _, which ->
                when (which) {
                    0 -> pickImageLauncher.launch(IMAGE_MIME_TYPES)
                    1 -> pickMultipleImagesLauncher.launch(IMAGE_MIME_TYPES)
                    2 -> pickFolderLauncher.launch(null)
                }
            }
            .show()
    }

    private fun loadImagesFromFolder(folderUri: Uri) {
        val imageUris = mutableListOf<String>()
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            folderUri,
            DocumentsContract.getTreeDocumentId(folderUri)
        )

        try {
            requireContext().contentResolver.query(
                childrenUri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_MIME_TYPE),
                null,
                null,
                null
            )?.use { cursor ->
                val documentIdColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val mimeTypeColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)

                while (cursor.moveToNext()) {
                    val documentId = cursor.getString(documentIdColumn)
                    val mimeType = cursor.getString(mimeTypeColumn)

                    if (mimeType?.startsWith("image/") == true) {
                        val documentUri = DocumentsContract.buildDocumentUriUsingTree(folderUri, documentId)
                        imageUris.add(documentUri.toString())
                    }
                }
            }

            if (imageUris.isNotEmpty()) {
                albumViewModel.addImagesToAlbum(albumId, imageUris)
                Toast.makeText(context, "Added ${imageUris.size} images", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "No images found in folder", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(context, "Error loading images from folder", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshAlbum() {
        val album = albumViewModel.getAlbumById(albumId)
        val folderUriString = album?.folderUri
        
        if (folderUriString == null) {
            Toast.makeText(context, "This album doesn't have a linked folder. Add images using 'Entire Folder' to enable refresh.", Toast.LENGTH_LONG).show()
            return
        }
        
        val folderUri = Uri.parse(folderUriString)
        val imageUris = mutableListOf<String>()
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            folderUri,
            DocumentsContract.getTreeDocumentId(folderUri)
        )

        try {
            requireContext().contentResolver.query(
                childrenUri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_MIME_TYPE),
                null,
                null,
                null
            )?.use { cursor ->
                val documentIdColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val mimeTypeColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)

                while (cursor.moveToNext()) {
                    val documentId = cursor.getString(documentIdColumn)
                    val mimeType = cursor.getString(mimeTypeColumn)

                    if (mimeType?.startsWith("image/") == true) {
                        val documentUri = DocumentsContract.buildDocumentUriUsingTree(folderUri, documentId)
                        imageUris.add(documentUri.toString())
                    }
                }
            }

            // Replace all images with freshly scanned ones
            albumViewModel.refreshAlbumImages(albumId, imageUris)
            Toast.makeText(context, "Refreshed: Found ${imageUris.size} images", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(context, "Error refreshing album. Make sure the folder still exists.", Toast.LENGTH_LONG).show()
        }
    }

    private fun showDeleteConfirmation(imageUri: String) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Delete Image")
            .setMessage("Are you sure you want to remove this image from the album?")
            .setPositiveButton("Delete") { _, _ ->
                albumViewModel.removeImageFromAlbum(albumId, imageUri)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRenameDialog() {
        val album = albumViewModel.getAlbumById(albumId) ?: return
        
        val editText = EditText(requireContext()).apply {
            setText(album.name)
            hint = "Album name"
            setPadding(48, 32, 48, 32)
            // Select all text for easy replacement
            selectAll()
        }
        
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Rename Album")
            .setView(editText)
            .setPositiveButton("Rename") { _, _ ->
                val newName = editText.text.toString().trim()
                if (newName.isNotEmpty()) {
                    albumViewModel.renameAlbum(albumId, newName)
                    Toast.makeText(context, "Album renamed", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Album name cannot be empty", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
        
        // Focus the EditText and show keyboard
        editText.requestFocus()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
