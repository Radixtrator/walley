package com.radixtrator.wall_e.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.recyclerview.widget.GridLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.radixtrator.wall_e.R
import com.radixtrator.wall_e.data.AlbumScreen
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
        private const val SETTINGS_PREFS = "wallpaper_settings"
        private const val KEY_SKIP_DELETE_CONFIRM_UNTIL = "skip_image_delete_confirm_until"
        private const val SKIP_CONFIRM_DURATION_MS = 24L * 60 * 60 * 1000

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
            showMessage(getString(R.string.album_images_not_persistable))
            return
        }

        albumViewModel.addImagesToAlbum(albumId, persisted.map { it.toString() })

        val skipped = uris.size - persisted.size
        showMessage(
            if (skipped > 0) getString(R.string.album_images_partially_added, persisted.size, skipped)
            else resources.getQuantityString(R.plurals.images_added, persisted.size, persisted.size)
        )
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
                // Remember the folder this replaces, so its photos can be swapped out.
                val oldFolder = albumViewModel.getAlbumById(albumId)?.folderUri
                // Save folder URI for future refreshes
                albumViewModel.setAlbumFolderUri(albumId, folderUri.toString())
                loadImagesFromFolder(folderUri, oldFolder)
            } catch (e: SecurityException) {
                Log.w(TAG, "Could not persist access to folder $folderUri", e)
                showMessage(getString(R.string.folder_read_error))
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
            showMessage(getString(R.string.album_load_error, e.message.orEmpty()))
        }
    }

    private fun setupRecyclerView() {
        imageAdapter = ImageAdapter { imageUri ->
            showDeleteConfirmation(imageUri)
        }
        
        binding.imagesRecyclerView.apply {
            // About 120dp per tile: 3 columns on a phone, more on tablets and unfolded screens.
            val widthDp = resources.configuration.screenWidthDp
            layoutManager = GridLayoutManager(context, (widthDp / 120).coerceAtLeast(3))
            adapter = imageAdapter
        }
    }

    private fun setupObservers() {
        albumViewModel.albums.observe(viewLifecycleOwner) { albums ->
            val album = albums?.find { it.id == albumId }
            if (album != null) {
                binding.albumNameTitle.text = album.name
                val count = album.imageUris.size
                binding.albumSubtitle.text = resources.getQuantityString(R.plurals.image_count, count, count)
                // Refresh only makes sense for albums linked to a folder.
                binding.refreshAlbumButton.visibility = if (album.folderUri != null) View.VISIBLE else View.GONE
                imageAdapter.updateImages(album.imageUris)
                updateEmptyState(album.imageUris.isEmpty())
                updateAccessBanner(album)
                updateScreenChips(album)
            } else {
                // Album was deleted (or restored away); leave the screen.
                parentFragmentManager.popBackStack()
            }
        }
    }

    private val screenChipIds = mapOf(
        AlbumScreen.BOTH to R.id.chip_screen_both,
        AlbumScreen.MAIN to R.id.chip_screen_main,
        AlbumScreen.COVER to R.id.chip_screen_cover
    )

    /** Foldables only (or an album already set to one screen): pick main, cover or both. */
    private fun updateScreenChips(album: com.radixtrator.wall_e.data.Album) {
        val show = album.screen != AlbumScreen.BOTH ||
            com.radixtrator.wall_e.ScreenDetector.isFoldable(requireContext())
        binding.screenRow.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) return
        val wanted = screenChipIds.getValue(album.screen)
        if (binding.screenChips.checkedChipId != wanted) {
            binding.screenChips.setOnCheckedStateChangeListener(null)
            binding.screenChips.check(wanted)
        }
        binding.screenChips.setOnCheckedStateChangeListener { _, ids ->
            val picked = screenChipIds.entries.firstOrNull { it.value == ids.firstOrNull() }?.key
                ?: return@setOnCheckedStateChangeListener
            if (picked != albumViewModel.getAlbumById(albumId)?.screen) {
                albumViewModel.setAlbumScreen(albumId, picked)
            }
        }
    }

    /**
     * After a reinstall the album still lists its photos, but this install has no access to them.
     * Say so, and offer the one fix that works: pick the folder again (or drop the dead entries).
     */
    private fun updateAccessBanner(album: com.radixtrator.wall_e.data.Album) {
        val unreadable = com.radixtrator.wall_e.PhotoAccess.unreadable(
            album, com.radixtrator.wall_e.PhotoAccess.grantedRoots(requireContext())
        )
        binding.accessBanner.visibility = if (unreadable.isEmpty()) View.GONE else View.VISIBLE
        if (unreadable.isEmpty()) return

        val oldFolder = album.folderUri
        if (oldFolder != null && unreadable.any { it.startsWith("$oldFolder/document/") }) {
            binding.accessBannerText.setText(R.string.reconnect_banner_folder)
            binding.accessBannerButton.setText(R.string.reconnect_folder)
            binding.accessBannerButton.setOnClickListener { reconnectFolderLauncher.launch(null) }
        } else {
            binding.accessBannerText.text =
                resources.getQuantityString(R.plurals.reconnect_banner_images, unreadable.size, unreadable.size)
            binding.accessBannerButton.setText(R.string.remove_unreadable)
            binding.accessBannerButton.setOnClickListener {
                val dead = unreadable.toSet()
                val keep = albumViewModel.getAlbumById(albumId)?.imageUris.orEmpty().filterNot { it in dead }
                albumViewModel.refreshAlbumImages(albumId, keep)
                showMessage(getString(R.string.unreadable_removed))
            }
        }
    }

    // Re-pick the album's folder after a reinstall. The new grant usually covers the very same
    // URIs; either way the folder's photos are rescanned and swapped in for the old entries.
    private val reconnectFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        uri ?: return@registerForActivityResult
        try {
            requireContext().contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            showMessage(getString(R.string.folder_read_error))
            return@registerForActivityResult
        }
        val oldFolder = albumViewModel.getAlbumById(albumId)?.folderUri
        albumViewModel.setAlbumFolderUri(albumId, uri.toString())
        val context = requireContext().applicationContext
        runFolderTask {
            val scanned = scanFolder(context, uri)
            val current = albumViewModel.getAlbumById(albumId)?.imageUris.orEmpty()
            val kept = current.filterNot { u ->
                (oldFolder != null && u.startsWith("$oldFolder/document/")) || u.startsWith("$uri/document/")
            }
            albumViewModel.refreshAlbumImages(albumId, kept + scanned)
            showMessage(resources.getQuantityString(R.plurals.images_refreshed, scanned.size, scanned.size))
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
        
        binding.albumNameTitle.setOnClickListener { showRenameDialog() }
        binding.renameAlbumButton.setOnClickListener { showRenameDialog() }
        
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

    /** Lists the images directly inside [folderUri]. Runs on a background thread. */
    private suspend fun scanFolder(context: android.content.Context, folderUri: Uri): List<String> =
        withContext(Dispatchers.IO) {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                folderUri,
                DocumentsContract.getTreeDocumentId(folderUri)
            )
            val imageUris = mutableListOf<String>()
            context.contentResolver.query(
                childrenUri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_MIME_TYPE),
                null,
                null,
                null
            )?.use { cursor ->
                val documentIdColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val mimeTypeColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (cursor.moveToNext()) {
                    if (cursor.getString(mimeTypeColumn)?.startsWith("image/") == true) {
                        val documentId = cursor.getString(documentIdColumn)
                        imageUris.add(DocumentsContract.buildDocumentUriUsingTree(folderUri, documentId).toString())
                    }
                }
            }
            imageUris
        }

    /** Runs [block] with the progress bar showing and the folder actions disabled. */
    private fun runFolderTask(block: suspend () -> Unit) {
        viewLifecycleOwner.lifecycleScope.launch {
            setFolderBusy(true)
            try {
                block()
            } catch (e: Exception) {
                Log.e(TAG, "Folder scan failed", e)
                showMessage(getString(R.string.folder_read_error))
            } finally {
                setFolderBusy(false)
            }
        }
    }

    private fun setFolderBusy(busy: Boolean) {
        val binding = _binding ?: return
        binding.folderProgress.visibility = if (busy) View.VISIBLE else View.GONE
        binding.refreshAlbumButton.isEnabled = !busy
        binding.addImagesFab.isEnabled = !busy
    }

    /**
     * Links [folderUri] to the album: its photos replace those of the previously linked folder
     * ([oldFolder]), while photos added one by one are kept. (Linking a different folder used
     * to append, leaving the old folder's photos in the album for good.)
     */
    private fun loadImagesFromFolder(folderUri: Uri, oldFolder: String?) {
        val context = requireContext().applicationContext
        runFolderTask {
            val imageUris = scanFolder(context, folderUri)
            val current = albumViewModel.getAlbumById(albumId)?.imageUris.orEmpty()
            val kept = current.filterNot { uri ->
                (oldFolder != null && uri.startsWith("$oldFolder/document/")) ||
                    uri.startsWith("$folderUri/document/")
            }
            albumViewModel.refreshAlbumImages(albumId, kept + imageUris)
            if (imageUris.isNotEmpty()) {
                showMessage(resources.getQuantityString(R.plurals.images_added, imageUris.size, imageUris.size))
            } else {
                showMessage(getString(R.string.no_images_in_folder))
            }
        }
    }

    private fun refreshAlbum() {
        val folderUriString = albumViewModel.getAlbumById(albumId)?.folderUri ?: return
        val folderUri = Uri.parse(folderUriString)
        val context = requireContext().applicationContext
        runFolderTask {
            val scanned = scanFolder(context, folderUri)
            // Replace only the images that came from this folder; keep ones added one by one.
            val treePrefix = "$folderUriString/document/"
            val current = albumViewModel.getAlbumById(albumId)?.imageUris.orEmpty()
            val kept = current.filterNot { it.startsWith(treePrefix) }
            albumViewModel.refreshAlbumImages(albumId, kept + scanned)
            showMessage(resources.getQuantityString(R.plurals.images_refreshed, scanned.size, scanned.size))
        }
    }

    private fun showMessage(message: String) {
        val binding = _binding ?: return
        Snackbar.make(binding.root, message, Snackbar.LENGTH_LONG)
            .setAnchorView(binding.addImagesFab.takeIf { it.isShown })
            .show()
    }

    private fun showDeleteConfirmation(imageUri: String) {
        val prefs = requireContext().getSharedPreferences(SETTINGS_PREFS, android.content.Context.MODE_PRIVATE)
        if (System.currentTimeMillis() < prefs.getLong(KEY_SKIP_DELETE_CONFIRM_UNTIL, 0L)) {
            // The user opted out of the dialog; offer Undo instead so a stray tap is recoverable.
            removeImageWithUndo(imageUri)
            return
        }

        val density = resources.displayMetrics.density
        val skipCheckBox = com.google.android.material.checkbox.MaterialCheckBox(requireContext()).apply {
            setText(R.string.image_remove_skip_confirm)
        }
        val container = android.widget.FrameLayout(requireContext()).apply {
            setPadding((20 * density).toInt(), (8 * density).toInt(), (20 * density).toInt(), 0)
            addView(skipCheckBox)
        }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.image_remove_title)
            .setMessage(R.string.image_remove_body)
            .setView(container)
            .setPositiveButton(R.string.image_remove_confirm) { _, _ ->
                if (skipCheckBox.isChecked) {
                    prefs.edit()
                        .putLong(KEY_SKIP_DELETE_CONFIRM_UNTIL, System.currentTimeMillis() + SKIP_CONFIRM_DURATION_MS)
                        .apply()
                }
                removeImageWithUndo(imageUri)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Removes [imageUri] from the album and shows a Snackbar that can put it back in place. */
    private fun removeImageWithUndo(imageUri: String) {
        val index = albumViewModel.getAlbumById(albumId)?.imageUris?.indexOf(imageUri) ?: -1
        albumViewModel.removeImageFromAlbum(albumId, imageUri)
        val binding = _binding ?: return
        Snackbar.make(binding.root, R.string.image_removed, Snackbar.LENGTH_LONG)
            .setAnchorView(binding.addImagesFab.takeIf { it.isShown })
            // The photo's read grant is only released minutes later (see UriGrants), so Undo
            // can always put it back.
            .setAction(R.string.undo) { albumViewModel.insertImage(albumId, imageUri, index) }
            .show()
    }

    private fun showRenameDialog() {
        val album = albumViewModel.getAlbumById(albumId) ?: return
        val density = resources.displayMetrics.density

        val input = com.google.android.material.textfield.TextInputEditText(requireContext()).apply {
            setText(album.name)
            setSingleLine()
            selectAll()
        }
        val inputLayout = com.google.android.material.textfield.TextInputLayout(requireContext()).apply {
            hint = getString(R.string.album_name_hint)
            addView(input)
        }
        val container = android.widget.FrameLayout(requireContext()).apply {
            setPadding((24 * density).toInt(), (8 * density).toInt(), (24 * density).toInt(), 0)
            addView(inputLayout)
        }

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.rename_album)
            .setView(container)
            .setPositiveButton(R.string.rename) { _, _ ->
                albumViewModel.renameAlbum(albumId, input.text.toString().trim())
            }
            .setNegativeButton(R.string.cancel, null)
            .show()

        // A blank name can't be saved, so the button says so instead of failing afterwards.
        val renameButton = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
        input.doAfterTextChanged { renameButton.isEnabled = !it.isNullOrBlank() }
        input.requestFocus()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
