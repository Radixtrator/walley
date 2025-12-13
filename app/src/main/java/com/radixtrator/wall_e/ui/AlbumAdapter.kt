package com.radixtrator.wall_e.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.radixtrator.wall_e.data.Album
import com.radixtrator.wall_e.databinding.ItemAlbumBinding

class AlbumAdapter(
    private val onAlbumClick: (Album) -> Unit,
    private val onSlideshowToggle: (Long) -> Unit,
    private val onDeleteClick: (Album) -> Unit
) : RecyclerView.Adapter<AlbumAdapter.AlbumViewHolder>() {

    private val albums = mutableListOf<Album>()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AlbumViewHolder {
        val binding = ItemAlbumBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return AlbumViewHolder(binding)
    }

    override fun onBindViewHolder(holder: AlbumViewHolder, position: Int) {
        holder.bind(albums[position])
    }

    override fun getItemCount(): Int = albums.size

    fun updateAlbums(newAlbums: List<Album>?) {
        this.albums.clear()
        if (newAlbums != null) {
            this.albums.addAll(newAlbums)
        }
        notifyDataSetChanged()
    }

    inner class AlbumViewHolder(private val binding: ItemAlbumBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(album: Album) {
            binding.albumName.text = album.name
            binding.slideshowCheckbox.isChecked = album.isInSlideshow
            
            // Click on album name to open details
            binding.albumName.setOnClickListener {
                onAlbumClick(album)
            }
            
            // Checkbox for slideshow toggle
            binding.slideshowCheckbox.setOnCheckedChangeListener { _, isChecked ->
                // Only trigger if the checked state actually changed from user interaction
                if (isChecked != album.isInSlideshow) {
                    onSlideshowToggle(album.id)
                }
            }
            
            // Delete button
            binding.deleteButton.setOnClickListener {
                onDeleteClick(album)
            }
        }
    }
}