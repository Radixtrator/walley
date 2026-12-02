package com.radixtrator.wall_e

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.edit
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * The donation ask.
 *
 * Setup asks once, as a page in the onboarding tutorial. After that, MainActivity counts cold
 * launches and asks again every [OPENS_BETWEEN_ASKS] opens, until the user ticks
 * "Don't ask me again" or taps Donate.
 */
object DonationPrompt {

    const val OPENS_BETWEEN_ASKS = 10

    private const val PREFS_NAME = "donation_prefs"
    private const val KEY_OPENS_SINCE_ASK = "opens_since_ask"
    private const val KEY_NEVER_ASK = "never_ask"

    fun openDonationPage(context: Context) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(context.getString(R.string.donate_url)))
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, R.string.about_no_app_for_link, Toast.LENGTH_SHORT).show()
        }
    }

    /** Call once per cold launch of the main screen; shows the dialog when it's due. */
    fun onAppOpened(activity: Activity) {
        val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_NEVER_ASK, false)) return

        val opens = prefs.getInt(KEY_OPENS_SINCE_ASK, 0) + 1
        if (opens < OPENS_BETWEEN_ASKS) {
            prefs.edit { putInt(KEY_OPENS_SINCE_ASK, opens) }
            return
        }
        prefs.edit { putInt(KEY_OPENS_SINCE_ASK, 0) }
        showDialog(activity)
    }

    private fun showDialog(activity: Activity) {
        val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val padding = activity.resources.getDimensionPixelSize(R.dimen.spacing_l)
        val checkBox = MaterialCheckBox(activity).apply {
            setText(R.string.donate_dont_ask_again)
        }
        val container = android.widget.FrameLayout(activity).apply {
            setPadding(padding, padding / 2, padding, 0)
            addView(checkBox)
        }

        MaterialAlertDialogBuilder(activity)
            .setIcon(R.drawable.ic_favorite)
            .setTitle(R.string.donate_dialog_title)
            .setMessage(R.string.donate_dialog_message)
            .setView(container)
            .setPositiveButton(R.string.donate_button) { _, _ ->
                // Someone who just tipped shouldn't be asked again.
                prefs.edit { putBoolean(KEY_NEVER_ASK, true) }
                openDonationPage(activity)
            }
            .setNegativeButton(R.string.donate_not_now) { _, _ ->
                if (checkBox.isChecked) prefs.edit { putBoolean(KEY_NEVER_ASK, true) }
            }
            .setOnCancelListener {
                if (checkBox.isChecked) prefs.edit { putBoolean(KEY_NEVER_ASK, true) }
            }
            .show()
    }
}
