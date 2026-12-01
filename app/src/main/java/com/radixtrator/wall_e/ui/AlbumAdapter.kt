package com.radixtrator.wall_e.ui

import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.radixtrator.wall_e.R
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

    private var needsAccess: Set<Long> = emptySet()

    fun updateAlbums(newAlbums: List<Album>?, needsAccess: Set<Long> = emptySet()) {
        this.needsAccess = needsAccess
        this.albums.clear()
        if (newAlbums != null) {
            this.albums.addAll(newAlbums)
        }
        notifyDataSetChanged()
    }

    inner class AlbumViewHolder(private val binding: ItemAlbumBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(album: Album) {
            binding.albumName.text = album.name
            // Detach the recycled row's old listener first, or setting isChecked fires it
            // and toggles whichever album this row showed before.
            binding.slideshowCheckbox.setOnCheckedChangeListener(null)
            binding.slideshowCheckbox.isChecked = album.isInSlideshow
            
            // Show image count
            val imageCount = album.imageUris.size
            val res = binding.root.resources
            val countText = res.getQuantityString(R.plurals.image_count, imageCount, imageCount)
            val screenText = when (album.screen) {
                com.radixtrator.wall_e.data.AlbumScreen.MAIN -> res.getString(R.string.album_screen_main)
                com.radixtrator.wall_e.data.AlbumScreen.COVER -> res.getString(R.string.album_screen_cover)
                com.radixtrator.wall_e.data.AlbumScreen.BOTH -> null
            }
            binding.albumImageCount.text = listOfNotNull(
                countText,
                screenText,
                res.getString(R.string.needs_access).takeIf { album.id in needsAccess }
            ).joinToString(" · ")
            binding.albumImageCount.setTextColor(
                com.google.android.material.color.MaterialColors.getColor(
                    binding.albumImageCount,
                    if (album.id in needsAccess) androidx.appcompat.R.attr.colorError
                    else com.google.android.material.R.attr.colorOnSurfaceVariant
                )
            )
            
            // Show slideshow status
            if (album.isInSlideshow) {
                binding.slideshowStatus.visibility = View.VISIBLE
                binding.slideshowStatus.setText(R.string.in_slideshow)
            } else {
                binding.slideshowStatus.visibility = View.GONE
            }
            
            // Load thumbnail from first image
            if (album.imageUris.isNotEmpty()) {
                Glide.with(binding.root.context)
                    .load(Uri.parse(album.imageUris.first()))
                    .thumbnail(0.1f)
                    .centerCrop()
                    .placeholder(R.drawable.ic_launcher_background)
                    .into(binding.albumThumbnail)
            } else {
                // Show placeholder if no images
                binding.albumThumbnail.setImageResource(R.drawable.ic_launcher_background)
            }
            
            // Click on card to open details
            binding.root.setOnClickListener {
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