package com.radixtrator.wall_e

import android.content.Context
import com.radixtrator.wall_e.data.Album

/**
 * Which stored photo URIs this install can still read.
 *
 * Access to photos picked through the Storage Access Framework belongs to one install of the
 * app. After a reinstall (or restoring a backup on a new phone) the URIs are still in the albums,
 * but the grants are gone until the user picks the folder or photos again.
 */
object PhotoAccess {

    /** URIs (single documents or whole folder trees) this install holds a read grant for. */
    fun grantedRoots(context: Context): List<String> =
        context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .map { it.uri.toString() }

    fun canRead(uri: String, grantedRoots: List<String>): Boolean =
        grantedRoots.any { root -> uri == root || uri.startsWith("$root/document/") }

    fun unreadable(album: Album, grantedRoots: List<String>): List<String> =
        album.imageUris.filterNot { canRead(it, grantedRoots) }

    fun needsAccess(album: Album, grantedRoots: List<String>): Boolean =
        album.imageUris.any { !canRead(it, grantedRoots) }
}
