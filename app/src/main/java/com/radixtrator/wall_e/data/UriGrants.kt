package com.radixtrator.wall_e.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Gives back photo read grants nobody needs any more.
 *
 * Android caps persisted URI grants per app (128 before Android 11, 512 after); once the cap
 * is reached picking new photos fails. So grants for photos and folders that no album
 * references are released.
 *
 * Release is deliberately *delayed* rather than done at the moment of removal: removing a
 * photo or album offers Undo, and a released grant for a single picked photo cannot be taken
 * back without the user picking it again. Every removal (re)schedules one job a few minutes
 * out ([RELEASE_DELAY_MINUTES], far longer than any Undo snackbar); it re-reads the albums at
 * that point, so anything restored by Undo is still referenced and keeps its grant. The job
 * also runs after boot / app update to catch removals the app never got to finish.
 *
 * Only read-only grants are considered: the auto-backup folder holds a read+write grant and is
 * never touched. Grants younger than [MIN_AGE_MS] are skipped so a photo picked a moment ago,
 * whose album write may still be in flight, is never released.
 */
object UriGrants {

    private const val TAG = "UriGrants"
    private const val WORK_NAME = "release_uri_grants"
    const val RELEASE_DELAY_MINUTES = 3L
    private const val MIN_AGE_MS = 60_000L

    fun scheduleRelease(context: Context) {
        val request = OneTimeWorkRequestBuilder<UriGrantReleaseWorker>()
            .setInitialDelay(RELEASE_DELAY_MINUTES, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    /**
     * The grants in [granted] (single photos or folder trees) that no album still uses, either
     * as its linked folder, as a photo, or as the tree a photo lives in.
     */
    fun unreferenced(granted: List<String>, albums: List<Album>): List<String> {
        val folders = albums.mapNotNull { it.folderUri }.toSet()
        val images = albums.flatMap { it.imageUris }
        val imageSet = images.toSet()
        return granted.filter { root ->
            root !in folders && root !in imageSet && images.none { it.startsWith("$root/document/") }
        }
    }

    /** Releases unreferenced read grants. Returns how many were released. */
    fun releaseUnreferenced(context: Context): Int {
        // Unreadable album data must never be taken to mean "no album needs anything".
        val albums = AppStore.loadAlbumsOrNull(context) ?: return 0
        val resolver = context.contentResolver
        val cutoff = System.currentTimeMillis() - MIN_AGE_MS
        val candidates = resolver.persistedUriPermissions
            .filter { it.isReadPermission && !it.isWritePermission && it.persistedTime < cutoff }
            .map { it.uri.toString() }

        var released = 0
        unreferenced(candidates, albums).forEach { uri ->
            try {
                resolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                released++
            } catch (e: SecurityException) {
                Log.w(TAG, "Could not release $uri", e)
            }
        }
        if (released > 0) Log.d(TAG, "Released $released unused photo grant(s)")
        return released
    }
}

class UriGrantReleaseWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        UriGrants.releaseUnreferenced(applicationContext)
        return Result.success()
    }
}
