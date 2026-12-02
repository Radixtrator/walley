package com.radixtrator.wall_e

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.tabs.TabLayoutMediator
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
        
        val viewPager = binding.viewPager
        val tabLayout = binding.tabs

        viewPagerAdapter = ViewPagerAdapter(this)
        viewPager.adapter = viewPagerAdapter

        TabLayoutMediator(tabLayout, viewPager) { tab, position ->
            tab.text = when (position) {
                0 -> getString(R.string.settings_tab)
                1 -> getString(R.string.albums_tab)
                2 -> getString(R.string.rules_tab)
                else -> null
            }
        }.attach()

        // The album detail screen lives on the back stack. Derive everything from it, so the
        // screen survives rotation and Back always matches what's visible.
        //
        // With predictive back (gesture navigation, targetSdk 34+), FragmentManager calls
        // onBackStackChanged when the swipe *starts* — while the entry is still on the stack —
        // and only onBackStackChangeCommitted when it finishes, before the count has dropped.
        // Reading the count right away would leave an empty detail screen behind, so every
        // callback re-checks once the FragmentManager has settled.
        supportFragmentManager.addOnBackStackChangedListener(object : FragmentManager.OnBackStackChangedListener {
            override fun onBackStackChanged() = scheduleDetailVisibilityUpdate()
            override fun onBackStackChangeCommitted(fragment: Fragment, pop: Boolean) =
                scheduleDetailVisibilityUpdate()
            override fun onBackStackChangeCancelled() = scheduleDetailVisibilityUpdate()
        })
        binding.toolbar.setNavigationOnClickListener { supportFragmentManager.popBackStack() }
        updateDetailVisibility()

        // Count real launches only, not rotations or other recreations.
        if (savedInstanceState == null) DonationPrompt.onAppOpened(this)
    }

    private fun scheduleDetailVisibilityUpdate() {
        binding.root.post { updateDetailVisibility() }
    }

    private fun updateDetailVisibility() {
        val detailOpen = supportFragmentManager.backStackEntryCount > 0
        binding.viewPager.visibility = if (detailOpen) View.GONE else View.VISIBLE
        binding.tabs.visibility = if (detailOpen) View.GONE else View.VISIBLE
        binding.detailFragmentContainer.visibility = if (detailOpen) View.VISIBLE else View.GONE
        supportActionBar?.setDisplayHomeAsUpEnabled(detailOpen)
        invalidateMenu()
    }

    override fun onAlbumAdded(albumName: String) {
        albumViewModel.addAlbum(albumName)
    }

    override fun onAlbumClick(albumId: Long) {
        val fragment = AlbumDetailFragment.newInstance(albumId)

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
        val rules = com.radixtrator.wall_e.data.AppStore.loadTimeRules(this)

        if (rules.any { it.isEnabled }) {
            TimeRuleScheduler.schedulePeriodicCheck(this)
        }
    }
}