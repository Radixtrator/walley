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

        albumViewModel.albums.observe(viewLifecycleOwner) { albums ->
            albumAdapter.updateAlbums(albums)
        }

        binding.addAlbumFab.setOnClickListener {
            AddAlbumDialogFragment().show(parentFragmentManager, "AddAlbumDialog")
        }
    }

    private fun showDeleteConfirmation(album: com.radixtrator.wall_e.data.Album) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Delete Album")
            .setMessage("Are you sure you want to delete \"${album.name}\"? This will also remove all images from this album.")
            .setPositiveButton("Delete") { _, _ ->
                albumViewModel.deleteAlbum(album.id)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}