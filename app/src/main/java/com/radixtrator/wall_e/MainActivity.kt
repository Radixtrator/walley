package com.radixtrator.wall_e

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.tabs.TabLayoutMediator
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.radixtrator.wall_e.data.TimeRule
import com.radixtrator.wall_e.databinding.ActivityMainBinding
import com.radixtrator.wall_e.ui.AddAlbumDialogFragment
import com.radixtrator.wall_e.ui.AlbumDetailFragment
import com.radixtrator.wall_e.ui.AlbumManagementFragment
import com.radixtrator.wall_e.ui.AlbumViewModel
import com.radixtrator.wall_e.ui.AlbumViewModelFactory
import com.radixtrator.wall_e.ui.ViewPagerAdapter

class MainActivity : AppCompatActivity(), 
    AddAlbumDialogFragment.AddAlbumDialogListener,
    AlbumManagementFragment.AlbumClickListener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var viewPagerAdapter: ViewPagerAdapter
    private val albumViewModel: AlbumViewModel by viewModels { AlbumViewModelFactory(application) }
    
    // Secret log viewer activation
    private var toolbarTapCount = 0
    private val tapHandler = Handler(Looper.getMainLooper())
    private val tapResetRunnable = Runnable { toolbarTapCount = 0 }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // Check if onboarding should be shown
        if (OnboardingActivity.shouldShowOnboarding(this)) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }

        // Initialize app logger
        AppLogger.init(this)
        AppLogger.i("MainActivity onCreate")

        // Enable edge-to-edge display
        enableEdgeToEdge()

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        
        // Schedule periodic album cleanup (every 12 hours)
        AlbumCleanupScheduler.schedulePeriodicCleanup(this)
        
        // Schedule time rule checks (every 15 minutes) if there are enabled rules
        scheduleTimeRulesIfNeeded()

        // Handle window insets for status bar and navigation bar
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, windowInsets ->
            val insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(0, insets.top, 0, insets.bottom)
            windowInsets
        }

        setSupportActionBar(binding.toolbar)
        
        // Secret log viewer: tap toolbar 5 times to open
        binding.toolbar.setOnClickListener {
            toolbarTapCount++
            tapHandler.removeCallbacks(tapResetRunnable)
            
            if (toolbarTapCount >= 5) {
                toolbarTapCount = 0
                Toast.makeText(this, "Opening debug logs...", Toast.LENGTH_SHORT).show()
                startActivity(Intent(this, LogViewerActivity::class.java))
            } else {
                // Reset counter after 2 seconds of inactivity
                tapHandler.postDelayed(tapResetRunnable, 2000)
            }
        }

        val viewPager = binding.viewPager
        val tabLayout = binding.tabs

        viewPagerAdapter = ViewPagerAdapter(this)
        viewPager.adapter = viewPagerAdapter

        TabLayoutMediator(tabLayout, viewPager) { tab, position ->
            tab.text = when (position) {
                0 -> getString(R.string.settings_tab)
                1 -> getString(R.string.albums_tab)
                else -> null
            }
        }.attach()

        // Handle back press for fragment navigation
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (supportFragmentManager.backStackEntryCount > 0) {
                    supportFragmentManager.popBackStack()
                    binding.viewPager.visibility = View.VISIBLE
                    binding.tabs.visibility = View.VISIBLE
                    binding.detailFragmentContainer.visibility = View.GONE
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    override fun onAlbumAdded(albumName: String) {
        albumViewModel.addAlbum(albumName)
    }

    override fun onAlbumClick(albumId: Long) {
        val fragment = AlbumDetailFragment.newInstance(albumId)
        binding.viewPager.visibility = View.GONE
        binding.tabs.visibility = View.GONE
        binding.detailFragmentContainer.visibility = View.VISIBLE
        
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(
                R.anim.slide_in_right,
                R.anim.slide_out_left,
                R.anim.slide_in_left,
                R.anim.slide_out_right
            )
            .replace(R.id.detail_fragment_container, fragment)
            .addToBackStack(null)
            .commit()
    }
    
    private fun scheduleTimeRulesIfNeeded() {
        val prefs = getSharedPreferences("time_rules_prefs", MODE_PRIVATE)
        val rulesJson = prefs.getString("time_rules", null) ?: return

        // Parse rather than substring-match: Gson's spacing is not guaranteed, and a rule named
        // something like «"isEnabled":true» would false-positive on a raw string search.
        val rules: List<TimeRule> = try {
            Gson().fromJson(rulesJson, object : TypeToken<List<TimeRule>>() {}.type)
        } catch (e: Exception) {
            AppLogger.e("Could not parse time rules: ${e.message}")
            return
        }

        if (rules.any { it.isEnabled }) {
            TimeRuleScheduler.schedulePeriodicCheck(this)
        }
    }
}