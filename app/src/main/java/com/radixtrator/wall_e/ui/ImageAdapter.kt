package com.radixtrator.wall_e.ui

import android.net.Uri
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.radixtrator.wall_e.databinding.ItemImageBinding

class ImageAdapter(
    private val onDeleteClick: (String) -> Unit
) : RecyclerView.Adapter<ImageAdapter.ImageViewHolder>() {

    private val imageUris = mutableListOf<String>()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ImageViewHolder {
        val binding = ItemImageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ImageViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ImageViewHolder, position: Int) {
        holder.bind(imageUris[position])
    }

    override fun getItemCount(): Int = imageUris.size

    fun updateImages(newImages: List<String>?) {
        this.imageUris.clear()
        if (newImages != null) {
            this.imageUris.addAll(newImages)
        }
        notifyDataSetChanged()
    }

    inner class ImageViewHolder(private val binding: ItemImageBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(imageUri: String) {
            binding.imageView.setImageURI(Uri.parse(imageUri))
            binding.deleteButton.setOnClickListener {
                onDeleteClick(imageUri)
            }
        }
    }
}
