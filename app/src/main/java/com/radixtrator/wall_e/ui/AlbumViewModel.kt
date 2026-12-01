package com.radixtrator.wall_e.ui

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import com.radixtrator.wall_e.data.Album
import com.radixtrator.wall_e.data.AlbumReferences
import com.radixtrator.wall_e.data.AppStore
import com.radixtrator.wall_e.data.UriGrants

/**
 * Albums for the UI. Every change goes through [AppStore] against the stored list, and the
 * LiveData follows the stored list, so writes from rule workers, the geofence receiver, the
 * cleanup worker or a restore show up here and are never overwritten by a stale copy.
 */
class AlbumViewModel(private val application: Application) : ViewModel() {

    private val prefs = application.getSharedPreferences(AppStore.ALBUM_PREFS, Context.MODE_PRIVATE)

    private val _albums = MutableLiveData<MutableList<Album>>(mutableListOf())
    val albums: LiveData<MutableList<Album>> = _albums

    // Held as a field: SharedPreferences only keeps a weak reference to listeners.
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == AppStore.KEY_ALBUMS || key == null) reload()
    }

    init {
        reload()
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
    }

    override fun onCleared() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
    }

    fun reload() {
        _albums.value = AppStore.loadAlbums(application).toMutableList()
    }

    private fun update(transform: (List<Album>) -> List<Album>): List<Album>? =
        AppStore.updateAlbums(application, transform)?.also { _albums.value = it.toMutableList() }

    private fun updateAlbum(albumId: Long, transform: (Album) -> Album) = update { albums ->
        albums.map { if (it.id == albumId) transform(it) else it }
    }

    fun addAlbum(albumName: String) = update { albums ->
        // Guarantee a unique id even if two albums are created within the same millisecond.
        var id = System.currentTimeMillis()
        while (albums.any { it.id == id }) id++
        albums + Album(id, albumName, emptyList())
    }

    fun addImagesToAlbum(albumId: Long, imageUris: List<String>) = updateAlbum(albumId) { album ->
        album.copy(imageUris = (album.imageUris + imageUris).distinct())
    }

    fun removeImageFromAlbum(albumId: Long, imageUri: String) {
        updateAlbum(albumId) { album -> album.copy(imageUris = album.imageUris - imageUri) }
        // Released later, not now, so Undo can still put the photo back; see UriGrants.
        UriGrants.scheduleRelease(application)
    }

    /** Puts [imageUri] back at [index] (clamped), e.g. to undo a removal. No-op if already present. */
    fun insertImage(albumId: Long, imageUri: String, index: Int) = updateAlbum(albumId) { album ->
        if (imageUri in album.imageUris) album
        else album.copy(
            imageUris = album.imageUris.toMutableList().apply {
                add(index.coerceIn(0, size), imageUri)
            }
        )
    }

    fun getAlbumById(albumId: Long): Album? = _albums.value?.find { it.id == albumId }

    fun toggleSlideshow(albumId: Long) = updateAlbum(albumId) { it.copy(isInSlideshow = !it.isInSlideshow) }

    fun setAlbumScreen(albumId: Long, screen: com.radixtrator.wall_e.data.AlbumScreen) =
        updateAlbum(albumId) { it.copy(screen = screen) }

    fun renameAlbum(albumId: Long, newName: String) = updateAlbum(albumId) { it.copy(name = newName) }

    /** Rule references removed by [deleteAlbum], kept so [restoreAlbum] can put them back. */
    private val removedRuleRefs = mutableMapOf<Long, AlbumReferences.Refs>()

    /**
     * Deletes the album and drops it from every rule, so no rule keeps pointing at an album
     * that no longer exists.
     */
    fun deleteAlbum(albumId: Long) {
        update { albums -> albums.filterNot { it.id == albumId } } ?: return
        removedRuleRefs[albumId] = AlbumReferences.removeFromRules(application, albumId)
        UriGrants.scheduleRelease(application)
    }

    /** Puts a deleted [album] back at [index], e.g. to undo a delete, with its rule references. */
    fun restoreAlbum(album: Album, index: Int) {
        update { albums ->
            if (albums.any { it.id == album.id }) albums
            else albums.toMutableList().apply { add(index.coerceIn(0, size), album) }
        }
        removedRuleRefs.remove(album.id)?.let { refs ->
            AlbumReferences.restoreToRules(application, album.id, refs)
        }
    }

    fun setAlbumFolderUri(albumId: Long, folderUri: String) {
        updateAlbum(albumId) { it.copy(folderUri = folderUri) }
        UriGrants.scheduleRelease(application) // The previous folder's grant may now be unused.
    }

    fun refreshAlbumImages(albumId: Long, newImageUris: List<String>) {
        updateAlbum(albumId) { it.copy(imageUris = newImageUris.distinct()) }
        UriGrants.scheduleRelease(application)
    }
}
