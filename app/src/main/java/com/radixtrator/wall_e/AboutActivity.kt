package com.radixtrator.wall_e

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.radixtrator.wall_e.ui.applySystemBarPadding
import com.radixtrator.wall_e.databinding.ActivityAboutBinding

class AboutActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAboutBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityAboutBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()

        binding.toolbar.setNavigationOnClickListener { finish() }

        binding.versionText.text = getString(R.string.about_version, BuildConfig.VERSION_NAME)

        binding.emailRow.setOnClickListener {
            val intent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("mailto:${getString(R.string.about_contact_email)}")
                putExtra(Intent.EXTRA_SUBJECT, getString(R.string.about_email_subject))
            }
            launchOrWarn(Intent.createChooser(intent, null))
        }

        binding.websiteRow.setOnClickListener {
            openUrl(getString(R.string.about_website_url))
        }

        binding.privacyRow.setOnClickListener {
            openUrl(getString(R.string.about_privacy_policy_url))
        }

        binding.githubRow.setOnClickListener {
            openUrl(getString(R.string.about_github_url))
        }

        binding.donateRow.setOnClickListener {
            DonationPrompt.openDonationPage(this)
        }

        binding.viewLogsButton.setOnClickListener {
            startActivity(Intent(this, LogViewerActivity::class.java))
        }
    }

    private fun openUrl(url: String) {
        launchOrWarn(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }

    /** A device with no browser or mail client should show a message, not crash. */
    private fun launchOrWarn(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.about_no_app_for_link, Toast.LENGTH_SHORT).show()
        }
    }
}
