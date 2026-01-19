package com.radixtrator.wall_e

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.radixtrator.wall_e.data.Album
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AlbumCleanupWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "Starting album cleanup...")
            
            val sharedPrefs = applicationContext.getSharedPreferences("album_prefs", Context.MODE_PRIVATE)
            val gson = Gson()
            val albumsJson = sharedPrefs.getString("albums", null)
            
            if (albumsJson == null) {
                Log.d(TAG, "No albums to clean up")
                return@withContext Result.success()
            }
            
            val type = object : TypeToken<MutableList<Album>>() {}.type
            val albums: MutableList<Album> = gson.fromJson(albumsJson, type)
            
            var totalRemoved = 0
            var albumsModified = 0
            
            // Check each album for invalid images
            albums.forEachIndexed { index, album ->
                val validImages = mutableListOf<String>()
                var removedCount = 0
                
                album.imageUris.forEach { uriString ->
                    if (isImageValid(uriString)) {
                        validImages.add(uriString)
                    } else {
                        Log.d(TAG, "Removing invalid image: $uriString from album: ${album.name}")
                        removedCount++
                    }
                }
                
                if (removedCount > 0) {
                    albums[index] = album.copy(imageUris = validImages)
                    totalRemoved += removedCount
                    albumsModified++
                }
            }
            
            // Save updated albums if any changes were made
            if (albumsModified > 0) {
                val updatedJson = gson.toJson(albums)
                sharedPrefs.edit().putString("albums", updatedJson).apply()
                Log.d(TAG, "Album cleanup complete: Removed $totalRemoved invalid images from $albumsModified albums")
            } else {
                Log.d(TAG, "Album cleanup complete: No invalid images found")
            }
            
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Error during album cleanup", e)
            Result.failure()
        }
    }
    
    private fun isImageValid(uriString: String): Boolean {
        return try {
            val uri = Uri.parse(uriString)
            val inputStream = applicationContext.contentResolver.openInputStream(uri)
            
            if (inputStream != null) {
                inputStream.close()
                true
            } else {
                false
            }
        } catch (e: SecurityException) {
            // Permission revoked
            false
        } catch (e: Exception) {
            // File not found, etc.
            false
        }
    }
    
    companion object {
        private const val TAG = "AlbumCleanupWorker"
        const val WORK_NAME = "album_cleanup_work"
    }
}
