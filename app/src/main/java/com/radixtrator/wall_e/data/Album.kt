package com.radixtrator.wall_e.data

data class Album(
    val id: Long,
    val name: String,
    val imageUris: List<String> = emptyList(),
    val isInSlideshow: Boolean = false,
    val folderUri: String? = null  // Store folder URI for refreshing
)