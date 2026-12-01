package com.radixtrator.wall_e

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.radixtrator.wall_e.data.AppStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Keeps a backup file (walley-backup.json) up to date in a folder the user picked, so a reinstall
 * or a new phone can be restored from it.
 *
 * Any change to albums, rules or user settings schedules a write a few seconds later; bursts of
 * changes collapse into one write.
 */
object AutoBackup {

    const val FILE_NAME = "walley-backup.json"
    private const val TAG = "AutoBackup"
    private const val PREFS = "auto_backup"
    private const val KEY_FOLDER = "folder"
    private const val KEY_LAST_SUCCESS = "last_success"
    private const val KEY_LAST_ERROR = "last_error"
    private const val WORK_NAME = "auto_backup"

    /** Settings keys worth a backup. The engine's own bookkeeping keys change constantly and aren't. */
    private val USER_SETTING_KEYS = setOf(
        "interval_value", "interval_unit", "random_order", "double_tap_enabled",
        "blur_lockscreen", "blur_strength", "rule_priority"
    )

    /** Lets a screen show backup status as it changes. Keep a reference to [listener]. */
    fun registerStatusListener(context: Context, listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs(context).registerOnSharedPreferenceChangeListener(listener)

    fun unregisterStatusListener(context: Context, listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs(context).unregisterOnSharedPreferenceChangeListener(listener)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun folder(context: Context): Uri? = prefs(context).getString(KEY_FOLDER, null)?.let(Uri::parse)

    fun isEnabled(context: Context): Boolean = folder(context) != null

    fun lastSuccess(context: Context): Long = prefs(context).getLong(KEY_LAST_SUCCESS, 0L)

    fun lastError(context: Context): String? = prefs(context).getString(KEY_LAST_ERROR, null)

    /** Turns automatic backup on for [treeUri] (from ACTION_OPEN_DOCUMENT_TREE) and backs up now. */
    fun enable(context: Context, treeUri: Uri) {
        context.contentResolver.takePersistableUriPermission(
            treeUri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        prefs(context).edit().putString(KEY_FOLDER, treeUri.toString()).remove(KEY_LAST_ERROR).apply()
        schedule(context, delaySeconds = 0)
    }

    fun disable(context: Context) {
        folder(context)?.let { uri ->
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
        }
        prefs(context).edit().clear().apply()
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    fun schedule(context: Context, delaySeconds: Long = 10) {
        if (!isEnabled(context)) return
        android.util.Log.d(TAG, "Backup scheduled in ${delaySeconds}s")
        val request = OneTimeWorkRequestBuilder<AutoBackupWorker>()
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    // SharedPreferences only keeps weak references to listeners, so they must be held here.
    // @Keep matters: these fields are written but never read, and R8 would otherwise remove
    // them in release builds, letting the listeners be garbage-collected.
    @androidx.annotation.Keep
    private var dataListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    @androidx.annotation.Keep
    private var settingsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    /** Called once from [WallEApplication]: backs up whenever the user's data changes. */
    fun watchForChanges(context: Context) {
        val app = context.applicationContext
        val onData = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> schedule(app) }
        val onSettings = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key in USER_SETTING_KEYS) schedule(app)
        }
        dataListener = onData
        settingsListener = onSettings
        for (name in listOf(AppStore.ALBUM_PREFS, AppStore.LOCATION_RULE_PREFS, AppStore.TIME_RULE_PREFS)) {
            app.getSharedPreferences(name, Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(onData)
        }
        app.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(onSettings)
    }

    /** Writes the backup file into the chosen folder, replacing the previous one. */
    internal fun writeNow(context: Context): Boolean {
        val tree = folder(context) ?: return true
        return try {
            val resolver = context.contentResolver
            val parent = DocumentsContract.buildDocumentUriUsingTree(
                tree, DocumentsContract.getTreeDocumentId(tree)
            )
            val target = findChild(context, tree, FILE_NAME)
                ?: DocumentsContract.createDocument(resolver, parent, "application/json", FILE_NAME)
                ?: throw java.io.IOException("Could not create $FILE_NAME")

            if (!BackupManager.writeBackup(context, target)) throw java.io.IOException("Write failed")
            android.util.Log.d(TAG, "Backup written to $target")
            prefs(context).edit()
                .putLong(KEY_LAST_SUCCESS, System.currentTimeMillis())
                .remove(KEY_LAST_ERROR)
                .apply()
            true
        } catch (e: Exception) {
            AppLogger.e("Automatic backup failed: ${e.message}")
            prefs(context).edit().putString(KEY_LAST_ERROR, e.message ?: e.javaClass.simpleName).apply()
            false
        }
    }

    private fun findChild(context: Context, tree: Uri, name: String): Uri? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(
            tree, DocumentsContract.getTreeDocumentId(tree)
        )
        context.contentResolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == name) return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
            }
        }
        return null
    }
}

class AutoBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        // A missing folder grant won't fix itself by retrying; the Settings screen shows the error.
        AutoBackup.writeNow(applicationContext)
        Result.success()
    }
}
