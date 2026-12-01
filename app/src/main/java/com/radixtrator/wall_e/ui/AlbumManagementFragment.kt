package com.radixtrator.wall_e.ui

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.radixtrator.wall_e.R
import com.radixtrator.wall_e.databinding.FragmentAlbumManagementBinding

class AlbumManagementFragment : Fragment() {

    private var _binding: FragmentAlbumManagementBinding? = null
    private val binding get() = _binding!!

    private val albumViewModel: AlbumViewModel by activityViewModels { 
        AlbumViewModelFactory(requireActivity().application) 
    }
    private lateinit var albumAdapter: AlbumAdapter
    private var albumClickListener: AlbumClickListener? = null

    interface AlbumClickListener {
        fun onAlbumClick(albumId: Long)
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        if (context is AlbumClickListener) {
            albumClickListener = context
        }
    }

    override fun onDetach() {
        super.onDetach()
        albumClickListener = null
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAlbumManagementBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        albumAdapter = AlbumAdapter(
            onAlbumClick = { album ->
                albumClickListener?.onAlbumClick(album.id)
            },
            onSlideshowToggle = { albumId ->
                albumViewModel.toggleSlideshow(albumId)
            },
            onDeleteClick = { album ->
                showDeleteConfirmation(album)
            }
        )
        binding.albumsRecyclerView.apply {
            layoutManager = LinearLayoutManager(context)
            adapter = albumAdapter
        }

        albumViewModel.albums.observe(viewLifecycleOwner) { albums -> showAlbums(albums) }

        // After a reinstall the first thing to do is usually to bring the old setup back.
        binding.restoreBackupButton.setOnClickListener {
            confirmRestore { restoreFilePicker.launch(BACKUP_MIME_TYPES) }
        }

        binding.addAlbumFab.setOnClickListener {
            showAddAlbumDialog()
        }

        binding.createFirstAlbumButton.setOnClickListener {
            showAddAlbumDialog()
        }
    }

    private val restoreFilePicker = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { restoreFromBackup(it, binding.root) } }

    private fun showAlbums(albums: List<com.radixtrator.wall_e.data.Album>) {
        // Flag albums whose photos this install can't open (typically after a reinstall).
        val roots = com.radixtrator.wall_e.PhotoAccess.grantedRoots(requireContext())
        val needAccess = albums.filter { com.radixtrator.wall_e.PhotoAccess.needsAccess(it, roots) }
            .map { it.id }.toSet()
        albumAdapter.updateAlbums(albums, needAccess)
        updateEmptyState(albums.isEmpty())
    }

    override fun onResume() {
        super.onResume()
        // Access may have been restored in an album's detail screen.
        albumViewModel.albums.value?.let { showAlbums(it) }
    }

    private fun showAddAlbumDialog() {
        AddAlbumDialogFragment().show(parentFragmentManager, "AddAlbumDialog")
    }
    
    private fun updateEmptyState(isEmpty: Boolean) {
        binding.emptyState.visibility = if (isEmpty) android.view.View.VISIBLE else android.view.View.GONE
        binding.albumsRecyclerView.visibility = if (isEmpty) android.view.View.GONE else android.view.View.VISIBLE
        // Hide FAB when showing empty state (button in empty state serves same purpose)
        binding.addAlbumFab.visibility = if (isEmpty) android.view.View.GONE else android.view.View.VISIBLE
    }

    private fun showDeleteConfirmation(album: com.radixtrator.wall_e.data.Album) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.delete_album_title)
            .setMessage(getString(R.string.delete_album_body, album.name))
            .setPositiveButton(R.string.delete) { _, _ -> deleteAlbumWithUndo(album) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Deletes [album] and offers Undo, which puts it back in the same place with its images. */
    private fun deleteAlbumWithUndo(album: com.radixtrator.wall_e.data.Album) {
        val index = albumViewModel.albums.value?.indexOfFirst { it.id == album.id } ?: -1
        albumViewModel.deleteAlbum(album.id)
        val binding = _binding ?: return
        com.google.android.material.snackbar.Snackbar
            .make(binding.root, getString(R.string.album_deleted, album.name), com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
            .setAnchorView(binding.addAlbumFab.takeIf { it.isShown })
            .setAction(R.string.undo) { albumViewModel.restoreAlbum(album, index) }
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}