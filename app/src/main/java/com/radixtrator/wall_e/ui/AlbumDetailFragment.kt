package com.radixtrator.wall_e.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.recyclerview.widget.GridLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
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

        fun newInstance(albumId: Long): AlbumDetailFragment {
            Log.d(TAG, "Creating new instance with albumId: $albumId")
            return AlbumDetailFragment().apply {
                arguments = Bundle().apply {
                    putLong(ARG_ALBUM_ID, albumId)
                }
            }
        }
    }

    // Permission launcher for Android 13+
    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            showImageSourceDialog()
        } else {
            Toast.makeText(context, "Permission denied", Toast.LENGTH_SHORT).show()
        }
    }

    // Single image picker
    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            // Take persistable permission
            requireContext().contentResolver.takePersistableUriPermission(
                it,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            albumViewModel.addImagesToAlbum(albumId, listOf(it.toString()))
        }
    }

    // Multiple images picker
    private val pickMultipleImagesLauncher = registerForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                try {
                    requireContext().contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (e: SecurityException) {
                    e.printStackTrace()
                }
            }
            albumViewModel.addImagesToAlbum(albumId, uris.map { it.toString() })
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
            checkPermissionAndShowDialog()
        }
        
        binding.addFirstImagesButton.setOnClickListener {
            checkPermissionAndShowDialog()
        }
        
        binding.albumNameTitle.setOnClickListener {
            showRenameDialog()
        }
        
        binding.refreshAlbumButton.setOnClickListener {
            refreshAlbum()
        }
    }

    private fun checkPermissionAndShowDialog() {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        when {
            ContextCompat.checkSelfPermission(requireContext(), permission) == 
                PackageManager.PERMISSION_GRANTED -> {
                showImageSourceDialog()
            }
            shouldShowRequestPermissionRationale(permission) -> {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Permission Required")
                    .setMessage("This app needs access to your photos to add them to albums.")
                    .setPositiveButton("OK") { _, _ ->
                        requestPermissionLauncher.launch(permission)
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            else -> {
                requestPermissionLauncher.launch(permission)
            }
        }
    }

    private fun showImageSourceDialog() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Add Images")
            .setItems(arrayOf("Single Image", "Multiple Images", "Entire Folder")) { _, which ->
                when (which) {
                    0 -> pickImageLauncher.launch("image/*")
                    1 -> pickMultipleImagesLauncher.launch("image/*")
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
