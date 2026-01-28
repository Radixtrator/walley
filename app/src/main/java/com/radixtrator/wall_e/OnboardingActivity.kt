package com.radixtrator.wall_e

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.tabs.TabLayoutMediator
import com.radixtrator.wall_e.databinding.ActivityOnboardingBinding

class OnboardingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOnboardingBinding
    
    companion object {
        private const val PREFS_NAME = "onboarding_prefs"
        private const val KEY_ONBOARDING_COMPLETE = "onboarding_complete"
        
        fun shouldShowOnboarding(context: Context): Boolean {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return !prefs.getBoolean(KEY_ONBOARDING_COMPLETE, false)
        }
        
        fun markOnboardingComplete(context: Context) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putBoolean(KEY_ONBOARDING_COMPLETE, true).apply()
        }
        
        fun resetOnboarding(context: Context) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putBoolean(KEY_ONBOARDING_COMPLETE, false).apply()
        }
    }

    private val pages = listOf(
        OnboardingPage(
            R.mipmap.ic_launcher,
            "Welcome to Wall-E",
            "Your personal wallpaper manager that automatically changes your wallpaper throughout the day."
        ),
        OnboardingPage(
            android.R.drawable.ic_menu_gallery,
            "Organize Your Photos",
            "Create albums and add your favorite photos. Wall-E will cycle through them as your wallpaper."
        ),
        OnboardingPage(
            android.R.drawable.ic_menu_recent_history,
            "Smart Automation",
            "Set up time-based and location-based rules to automatically switch between albums."
        ),
        OnboardingPage(
            android.R.drawable.ic_secure,
            "Grant Permissions",
            "Wall-E needs access to your photos to display them as wallpapers. Tap 'Get Started' to grant permission."
        )
    )
    
    // Permission launcher for storage/media
    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Whether granted or not, proceed to main activity
        goToMainActivity()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityOnboardingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupViewPager()
        setupButtons()
    }

    private fun setupViewPager() {
        val adapter = OnboardingAdapter(pages)
        binding.onboardingPager.adapter = adapter
        
        // Use TabLayoutMediator to connect TabLayout with ViewPager2
        TabLayoutMediator(binding.tabIndicator, binding.onboardingPager) { _, _ -> 
            // No text needed for dot indicators
        }.attach()
        
        // Update button text based on page
        binding.onboardingPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                binding.nextButton.text = if (position == pages.lastIndex) "Get Started" else "Next"
            }
        })
    }
    
    private fun setupButtons() {
        binding.skipButton.setOnClickListener {
            finishOnboarding()
        }
        
        binding.nextButton.setOnClickListener {
            if (binding.onboardingPager.currentItem == pages.lastIndex) {
                finishOnboarding()
            } else {
                binding.onboardingPager.currentItem++
            }
        }
    }

    private fun finishOnboarding() {
        markOnboardingComplete(this)
        requestStoragePermission()
    }
    
    private fun requestStoragePermission() {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        
        when {
            ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED -> {
                goToMainActivity()
            }
            else -> {
                requestPermissionLauncher.launch(permission)
            }
        }
    }
    
    private fun goToMainActivity() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (binding.onboardingPager.currentItem > 0) {
            binding.onboardingPager.currentItem--
        } else {
            super.onBackPressed()
        }
    }
}

data class OnboardingPage(
    val imageRes: Int,
    val title: String,
    val description: String
)

class OnboardingAdapter(
    private val pages: List<OnboardingPage>
) : RecyclerView.Adapter<OnboardingAdapter.PageViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_onboarding_page, parent, false)
        return PageViewHolder(view)
    }

    override fun onBindViewHolder(holder: PageViewHolder, position: Int) {
        holder.bind(pages[position])
    }

    override fun getItemCount() = pages.size

    inner class PageViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val image: ImageView = view.findViewById(R.id.onboarding_image)
        private val title: TextView = view.findViewById(R.id.onboarding_title)
        private val description: TextView = view.findViewById(R.id.onboarding_description)

        fun bind(page: OnboardingPage) {
            image.setImageResource(page.imageRes)
            title.text = page.title
            description.text = page.description
        }
    }
}
