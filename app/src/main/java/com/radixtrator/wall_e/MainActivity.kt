package com.radixtrator.wall_e

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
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

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)

        val viewPager = binding.viewPager
        val tabLayout = binding.tabs

        viewPagerAdapter = ViewPagerAdapter(this)
        viewPager.adapter = viewPagerAdapter

        TabLayoutMediator(tabLayout, viewPager) { tab, position ->
            tab.text = when (position) {
                0 -> "Settings"
                1 -> "Album Management"
                else -> null
            }
        }.attach()

        binding.setWallpaperButton.setOnClickListener {
            val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
            intent.putExtra(
                WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                ComponentName(this, MyWallpaperService::class.java)
            )
            startActivity(intent)
        }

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

    override fun onResume() {
        super.onResume()
        checkWallpaper()
    }

    private fun checkWallpaper() {
        val wallpaperManager = WallpaperManager.getInstance(this)
        val wallpaperInfo = wallpaperManager.wallpaperInfo
        if (wallpaperInfo != null && wallpaperInfo.packageName == packageName) {
            binding.setWallpaperBanner.visibility = View.GONE
        } else {
            binding.setWallpaperBanner.visibility = View.VISIBLE
        }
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
            .replace(R.id.detail_fragment_container, fragment)
            .addToBackStack(null)
            .commit()
    }
}