package com.radixtrator.wall_e

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.radixtrator.wall_e.databinding.ActivityAboutBinding

class AboutActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAboutBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAboutBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Setup toolbar
        binding.toolbar.setNavigationOnClickListener {
            finish()
        }

        // Set version from BuildConfig
        try {
            val packageInfo = packageManager.getPackageInfo(packageName, 0)
            binding.versionText.text = "Version ${packageInfo.versionName}"
        } catch (e: Exception) {
            binding.versionText.text = "Version 1.0.0"
        }

        // Setup click listeners for contact info
        binding.emailRow.setOnClickListener {
            val intent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("mailto:contact@example.com")
                putExtra(Intent.EXTRA_SUBJECT, "Wall-E App Feedback")
            }
            startActivity(Intent.createChooser(intent, "Send Email"))
        }

        binding.websiteRow.setOnClickListener {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
            startActivity(intent)
        }

        binding.githubRow.setOnClickListener {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Radixtrator/Wall-E"))
            startActivity(intent)
        }
        
        // View debug logs
        binding.viewLogsButton.setOnClickListener {
            startActivity(Intent(this, LogViewerActivity::class.java))
        }
    }
}
