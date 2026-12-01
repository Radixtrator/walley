package com.radixtrator.wall_e.ui

import android.net.Uri
import android.view.View
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.radixtrator.wall_e.AutomationSync
import com.radixtrator.wall_e.BackupManager
import com.radixtrator.wall_e.PhotoAccess
import com.radixtrator.wall_e.R
import com.radixtrator.wall_e.data.AppStore

/** MIME types a backup file may show up as; some file providers don't know .json. */
val BACKUP_MIME_TYPES = arrayOf("application/json", "application/octet-stream", "text/*")

/** Asks before replacing everything, then runs [pickFile]. */
fun Fragment.confirmRestore(pickFile: () -> Unit) {
    MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.restore_backup_title)
        .setMessage(R.string.restore_backup_body)
        .setPositiveButton(R.string.restore_backup_confirm) { _, _ -> pickFile() }
        .setNegativeButton(R.string.cancel, null)
        .show()
}

/**
 * Restores the backup at [uri], re-arms rules, and — because a reinstalled app loses access to
 * the photos it had — explains how to reconnect albums when that's needed.
 * The ViewModels follow the stored data, so the screens update by themselves.
 */
fun Fragment.restoreFromBackup(uri: Uri, snackbarHost: View) {
    val context = requireContext()
    when (val result = BackupManager.restoreBackup(context, uri)) {
        is BackupManager.RestoreResult.Success -> {
            AutomationSync.resync(context)
            val rules = result.locationRuleCount + result.timeRuleCount
            Snackbar.make(
                snackbarHost,
                resources.getQuantityString(R.plurals.restore_done_albums, result.albumCount, result.albumCount) +
                    ", " + resources.getQuantityString(R.plurals.restore_done_rules, rules, rules),
                Snackbar.LENGTH_LONG
            ).show()

            val roots = PhotoAccess.grantedRoots(context)
            val needAccess = AppStore.loadAlbums(context).count { PhotoAccess.needsAccess(it, roots) }
            if (needAccess > 0) {
                MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.reconnect_title)
                    .setMessage(resources.getQuantityString(R.plurals.reconnect_body, needAccess, needAccess))
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }
        is BackupManager.RestoreResult.Error ->
            Snackbar.make(snackbarHost, result.message, Snackbar.LENGTH_LONG).show()
    }
}
