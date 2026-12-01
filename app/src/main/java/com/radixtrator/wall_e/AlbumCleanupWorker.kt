package com.radixtrator.wall_e

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.radixtrator.wall_e.data.AppStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException

/**
 * Removes images whose files are gone from albums.
 *
 * This deletes user data, so it is deliberately conservative:
 * - Only "file not found" counts as gone. A missing permission (e.g. after a restore onto a
 *   new device) or any other error (SD card unmounted, cloud provider offline) keeps the image,
 *   since the user can still fix those by re-linking or re-mounting.
 * - An image must be missing on [MISSES_BEFORE_REMOVAL] consecutive runs before it is removed.
 * - If every image checked is missing at once, it is treated as an outage and nothing is removed.
 * - Removal goes through [AppStore], so only those URIs are dropped from the *current* list.
 */
class AlbumCleanupWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    private enum class Check { OK, MISSING, UNKNOWN }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "Starting album cleanup...")

            val albums = AppStore.loadAlbums(applicationContext)
            val allUris = albums.flatMap { it.imageUris }.distinct()
            if (allUris.isEmpty()) {
                Log.d(TAG, "No images to check")
                return@withContext Result.success()
            }

            val results = allUris.associateWith { check(it) }
            val missing = results.filterValues { it == Check.MISSING }.keys

            val counterPrefs = applicationContext.getSharedPreferences(COUNTER_PREFS, Context.MODE_PRIVATE)

            if (missing.size == allUris.size) {
                Log.w(TAG, "All ${allUris.size} images unreadable; assuming storage outage, removing nothing")
                AppLogger.w("Cleanup skipped: no images readable (storage unavailable?)")
                return@withContext Result.success()
            }

            // Update consecutive-miss counters: reset for anything not missing, bump the rest.
            val previous = counterPrefs.all
            val editor = counterPrefs.edit().clear()
            val toRemove = mutableSetOf<String>()
            for (uri in missing) {
                val count = ((previous[uri] as? Int) ?: 0) + 1
                if (count >= MISSES_BEFORE_REMOVAL) toRemove += uri else editor.putInt(uri, count)
            }
            editor.apply()

            if (toRemove.isEmpty()) {
                Log.d(TAG, "Album cleanup complete: ${missing.size} missing image(s) on watch, none removed")
                return@withContext Result.success()
            }

            AppStore.updateAlbums(applicationContext) { current ->
                current.map { album ->
                    if (album.imageUris.any { it in toRemove }) {
                        album.copy(imageUris = album.imageUris.filterNot { it in toRemove })
                    } else album
                }
            }
            MyWallpaperService.notifyAlbumsChanged(applicationContext)

            Log.d(TAG, "Album cleanup complete: removed ${toRemove.size} missing image(s)")
            AppLogger.i("Cleanup removed ${toRemove.size} image(s) that no longer exist")
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Error during album cleanup", e)
            Result.failure()
        }
    }

    private fun check(uriString: String): Check = try {
        applicationContext.contentResolver.openInputStream(Uri.parse(uriString))
            ?.use { Check.OK } ?: Check.UNKNOWN
    } catch (e: FileNotFoundException) {
        Check.MISSING
    } catch (e: Exception) {
        // SecurityException (no grant), provider offline, etc.: keep the image.
        Check.UNKNOWN
    }

    companion object {
        private const val TAG = "AlbumCleanupWorker"
        const val WORK_NAME = "album_cleanup_work"
        private const val COUNTER_PREFS = "album_cleanup_misses"
        private const val MISSES_BEFORE_REMOVAL = 3
    }
}
