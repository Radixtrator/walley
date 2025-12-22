package com.radixtrator.wall_e.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.radixtrator.wall_e.data.Album

class AlbumViewModel(application: Application) : ViewModel() {

    private val sharedPreferences = application.getSharedPreferences("album_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()

    private val _albums = MutableLiveData<MutableList<Album>>(mutableListOf())
    val albums: LiveData<MutableList<Album>> = _albums

    init {
        loadAlbums()
    }

    fun addAlbum(albumName: String) {
        val currentAlbums = _albums.value ?: mutableListOf()
        val newAlbum = Album(System.currentTimeMillis(), albumName, emptyList())
        currentAlbums.add(newAlbum)
        _albums.value = currentAlbums
        saveAlbums()
    }

    fun addImagesToAlbum(albumId: Long, imageUris: List<String>) {
        val currentAlbums = _albums.value ?: mutableListOf()
        val albumIndex = currentAlbums.indexOfFirst { it.id == albumId }
        if (albumIndex != -1) {
            val album = currentAlbums[albumIndex]
            val updatedImages = album.imageUris.toMutableList()
            updatedImages.addAll(imageUris)
            currentAlbums[albumIndex] = album.copy(imageUris = updatedImages)
            _albums.value = currentAlbums
            saveAlbums()
        }
    }

    fun removeImageFromAlbum(albumId: Long, imageUri: String) {
        val currentAlbums = _albums.value ?: mutableListOf()
        val albumIndex = currentAlbums.indexOfFirst { it.id == albumId }
        if (albumIndex != -1) {
            val album = currentAlbums[albumIndex]
            val updatedImages = album.imageUris.toMutableList()
            updatedImages.remove(imageUri)
            currentAlbums[albumIndex] = album.copy(imageUris = updatedImages)
            _albums.value = currentAlbums
            saveAlbums()
        }
    }

    fun getAlbumById(albumId: Long): Album? {
        return _albums.value?.find { it.id == albumId }
    }

    fun toggleSlideshow(albumId: Long) {
        val currentAlbums = _albums.value ?: mutableListOf()
        val albumIndex = currentAlbums.indexOfFirst { it.id == albumId }
        if (albumIndex != -1) {
            val album = currentAlbums[albumIndex]
            currentAlbums[albumIndex] = album.copy(isInSlideshow = !album.isInSlideshow)
            _albums.value = currentAlbums
            saveAlbums()
        }
    }

    fun renameAlbum(albumId: Long, newName: String) {
        val currentAlbums = _albums.value ?: mutableListOf()
        val albumIndex = currentAlbums.indexOfFirst { it.id == albumId }
        if (albumIndex != -1) {
            val album = currentAlbums[albumIndex]
            currentAlbums[albumIndex] = album.copy(name = newName)
            _albums.value = currentAlbums
            saveAlbums()
        }
    }

    fun deleteAlbum(albumId: Long) {
        val currentAlbums = _albums.value ?: mutableListOf()
        currentAlbums.removeAll { it.id == albumId }
        _albums.value = currentAlbums
        saveAlbums()
    }

    fun setAlbumFolderUri(albumId: Long, folderUri: String) {
        val currentAlbums = _albums.value ?: mutableListOf()
        val albumIndex = currentAlbums.indexOfFirst { it.id == albumId }
        if (albumIndex != -1) {
            val album = currentAlbums[albumIndex]
            currentAlbums[albumIndex] = album.copy(folderUri = folderUri)
            _albums.value = currentAlbums
            saveAlbums()
        }
    }

    fun refreshAlbumImages(albumId: Long, newImageUris: List<String>) {
        val currentAlbums = _albums.value ?: mutableListOf()
        val albumIndex = currentAlbums.indexOfFirst { it.id == albumId }
        if (albumIndex != -1) {
            val album = currentAlbums[albumIndex]
            currentAlbums[albumIndex] = album.copy(imageUris = newImageUris)
            _albums.value = currentAlbums
            saveAlbums()
        }
    }

    private fun saveAlbums() {
        val albumsJson = gson.toJson(_albums.value)
        sharedPreferences.edit().putString("albums", albumsJson).apply()
    }

    private fun loadAlbums() {
        val albumsJson = sharedPreferences.getString("albums", null)
        if (albumsJson != null) {
            val type = object : TypeToken<MutableList<Album>>() {}.type
            _albums.value = gson.fromJson(albumsJson, type)
        }
    }
}