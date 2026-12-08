package com.radixtrator.wall_e.ui

import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import com.bumptech.glide.Glide
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.snackbar.Snackbar
import com.radixtrator.wall_e.AboutActivity
import com.radixtrator.wall_e.AutoBackup
import com.radixtrator.wall_e.BackupManager
import com.radixtrator.wall_e.LogViewerActivity
import com.radixtrator.wall_e.MyWallpaperService
import com.radixtrator.wall_e.OnboardingActivity
import com.radixtrator.wall_e.R
import com.radixtrator.wall_e.ScreenDetector
import com.radixtrator.wall_e.data.ScreenKind
import com.radixtrator.wall_e.databinding.FragmentSettingsBinding

class SettingsFragment : Fragment() {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private var isLoadingSettings = false

    private val settingsPrefs
        get() = requireContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val restoreFilePicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { restoreFromBackup(it, binding.root) } }

    private val backupFileCreator = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let { performBackup(it) } }

    private val autoBackupFolderPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            try {
                AutoBackup.enable(requireContext(), uri)
            } catch (e: SecurityException) {
                showSnackbar(getString(R.string.folder_read_error))
            }
        }
        updateAutoBackupRow()
    }

    /** Preset chip id → (value, unit) where unit is 0=seconds, 1=minutes, 2=hours. */
    private val presets = mapOf(
        R.id.chip_1m to (1 to UNIT_MINUTES),
        R.id.chip_5m to (5 to UNIT_MINUTES),
        R.id.chip_15m to (15 to UNIT_MINUTES),
        R.id.chip_1h to (1 to UNIT_HOURS),
        R.id.chip_6h to (6 to UNIT_HOURS)
    )

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupMenu()

        binding.setWallpaperButton.setOnClickListener {
            requireContext().openLiveWallpaperPicker()
        }

        // Whole rows toggle their switch, so the touch target is the full row.
        bindSwitchRow(binding.randomOrderRow, binding.randomOrderSwitch)
        bindSwitchRow(binding.doubleTapRow, binding.doubleTapSwitch)
        bindSwitchRow(binding.blurLockscreenRow, binding.blurLockscreenSwitch)

        binding.randomOrderSwitch.setOnCheckedChangeListener { _, _ -> saveToggles() }
        binding.doubleTapSwitch.setOnCheckedChangeListener { _, _ -> saveToggles() }
        binding.blurLockscreenSwitch.setOnCheckedChangeListener { _, isChecked ->
            binding.blurStrengthGroup.visibility = if (isChecked) View.VISIBLE else View.GONE
            saveToggles()
        }
        binding.blurStrengthSlider.addOnChangeListener { _, value, _ ->
            binding.blurStrengthValue.text = value.toInt().toString()
            saveToggles()
        }

        setupIntervalControls()
        loadSettings()
        setupBackupSection()
    }

    // ---- Backup & restore -------------------------------------------------------------------

    // Refreshes the automatic backup summary when a backup finishes in the background.
    private val autoBackupStatusListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> updateAutoBackupRow() }

    private fun setupBackupSection() {
        AutoBackup.registerStatusListener(requireContext(), autoBackupStatusListener)
        binding.backupNowRow.setOnClickListener {
            backupFileCreator.launch(BackupManager.suggestedFileName())
        }
        binding.restoreRow.setOnClickListener {
            confirmRestore { restoreFilePicker.launch(BACKUP_MIME_TYPES) }
        }
        // The switch reflects whether a folder is set; tapping asks for one or turns it off.
        binding.autoBackupRow.setOnClickListener { toggleAutoBackup() }
        binding.autoBackupSwitch.setOnClickListener { toggleAutoBackup() }
        updateAutoBackupRow()
    }

    private fun toggleAutoBackup() {
        if (AutoBackup.isEnabled(requireContext())) {
            AutoBackup.disable(requireContext())
            updateAutoBackupRow()
        } else {
            showSnackbar(getString(R.string.auto_backup_folder_hint))
            autoBackupFolderPicker.launch(null)
        }
    }

    private fun updateAutoBackupRow() {
        val binding = _binding ?: return
        val context = requireContext()
        val folder = AutoBackup.folder(context)
        binding.autoBackupSwitch.isChecked = folder != null
        binding.autoBackupSummary.text = when {
            folder == null -> getString(R.string.setting_auto_backup_off)
            AutoBackup.lastError(context) != null -> getString(R.string.setting_auto_backup_error)
            else -> {
                val last = AutoBackup.lastSuccess(context)
                val whenText = if (last > 0) {
                    getString(
                        R.string.setting_auto_backup_last,
                        DateUtils.getRelativeTimeSpanString(last, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                    )
                } else {
                    getString(R.string.setting_auto_backup_pending)
                }
                getString(R.string.setting_auto_backup_on, folderName(folder), whenText)
            }
        }
    }

    /** "Documents" rather than "primary:Documents". */
    private fun folderName(tree: Uri): String =
        runCatching { android.provider.DocumentsContract.getTreeDocumentId(tree) }
            .getOrNull()?.substringAfterLast(':')?.substringAfterLast('/')?.ifBlank { null }
            ?: tree.lastPathSegment ?: tree.toString()

    private fun bindSwitchRow(row: View, switch: MaterialSwitch) {
        row.setOnClickListener { switch.toggle() }
    }

    // ---- Interval ---------------------------------------------------------------------------

    private fun setupIntervalControls() {
        val units = resources.getStringArray(R.array.time_units)
        // setSimpleItems uses a non-filtering adapter; a plain ArrayAdapter filters by the
        // field's current text, so the menu would only ever offer the unit already selected.
        binding.intervalUnitDropdown.setSimpleItems(units)

        binding.intervalChips.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isLoadingSettings) return@setOnCheckedStateChangeListener
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val preset = presets[id]
            if (preset != null) {
                binding.customIntervalRow.visibility = View.GONE
                saveInterval(preset.first, preset.second)
            } else {
                // Custom: prefill with the current interval and let the user edit it.
                binding.customIntervalRow.visibility = View.VISIBLE
                val (value, unit) = currentInterval()
                showCustomInterval(value, unit)
            }
        }

        binding.intervalUnitDropdown.setOnItemClickListener { _, _, _, _ -> validateAndSaveCustomInterval() }
        binding.intervalValueEditText.doAfterTextChanged { validateAndSaveCustomInterval() }
        binding.intervalValueEditText.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) v.clearFocus()
            false
        }
    }

    private fun selectedUnit(): Int {
        val units = resources.getStringArray(R.array.time_units)
        return units.indexOf(binding.intervalUnitDropdown.text.toString()).takeIf { it >= 0 } ?: UNIT_MINUTES
    }

    /** Saves only valid values, and says why when it can't. */
    private fun validateAndSaveCustomInterval() {
        if (isLoadingSettings) return
        val value = binding.intervalValueEditText.text?.toString()?.toIntOrNull()
        val unit = selectedUnit()
        val error = when {
            value == null || value <= 0 -> getString(R.string.interval_error_empty)
            unit == UNIT_SECONDS && value < 5 -> getString(R.string.interval_error_min_seconds)
            else -> null
        }
        binding.intervalValueLayout.error = error
        if (error == null && value != null) saveInterval(value, unit)
    }

    private fun showCustomInterval(value: Int, unit: Int) {
        val wasLoading = isLoadingSettings
        isLoadingSettings = true
        binding.intervalValueEditText.setText(value.toString())
        binding.intervalUnitDropdown.setText(resources.getStringArray(R.array.time_units)[unit], false)
        binding.intervalValueLayout.error = null
        isLoadingSettings = wasLoading
    }

    private fun currentInterval(): Pair<Int, Int> =
        settingsPrefs.getInt("interval_value", 5) to settingsPrefs.getInt("interval_unit", UNIT_MINUTES).coerceIn(0, 2)

    private fun saveInterval(value: Int, unit: Int) {
        settingsPrefs.edit()
            .putInt("interval_value", value)
            .putInt("interval_unit", unit)
            .apply()
    }

    // ---- Load / save ------------------------------------------------------------------------

    private fun saveToggles() {
        if (isLoadingSettings) return
        settingsPrefs.edit()
            .putBoolean("random_order", binding.randomOrderSwitch.isChecked)
            .putBoolean("double_tap_enabled", binding.doubleTapSwitch.isChecked)
            .putBoolean("blur_lockscreen", binding.blurLockscreenSwitch.isChecked)
            .putInt("blur_strength", binding.blurStrengthSlider.value.toInt())
            .apply()
    }

    private fun loadSettings() {
        isLoadingSettings = true
        val prefs = settingsPrefs
        val blurLockscreen = prefs.getBoolean("blur_lockscreen", false)
        // The slider throws on values off its 5-step grid, so snap anything older to it.
        val blurStrength = (prefs.getInt("blur_strength", 50).coerceIn(0, 100) / 5) * 5

        val (value, unit) = currentInterval()
        val presetId = presets.entries.firstOrNull { it.value == (value to unit) }?.key
        binding.intervalChips.check(presetId ?: R.id.chip_custom)
        binding.customIntervalRow.visibility = if (presetId == null) View.VISIBLE else View.GONE
        showCustomInterval(value, unit)

        binding.randomOrderSwitch.isChecked = prefs.getBoolean("random_order", false)
        binding.doubleTapSwitch.isChecked = prefs.getBoolean("double_tap_enabled", true)
        binding.blurLockscreenSwitch.isChecked = blurLockscreen
        binding.blurStrengthSlider.value = blurStrength.toFloat()
        binding.blurStrengthValue.text = blurStrength.toString()
        binding.blurStrengthGroup.visibility = if (blurLockscreen) View.VISIBLE else View.GONE
        isLoadingSettings = false
    }

    // ---- Menu, backup, restore --------------------------------------------------------------

    private fun setupMenu() {
        val menuHost: MenuHost = requireActivity()
        menuHost.addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                menuInflater.inflate(R.menu.menu_settings, menu)
            }

            override fun onPrepareMenu(menu: Menu) {
                // The tabs stay resumed under the album detail screen; don't show this menu there.
                val detailOpen = requireActivity().supportFragmentManager.backStackEntryCount > 0
                for (i in 0 until menu.size()) menu.getItem(i).isVisible = !detailOpen
            }

            override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                return when (menuItem.itemId) {
                    R.id.action_logs -> {
                        startActivity(Intent(requireContext(), LogViewerActivity::class.java))
                        true
                    }
                    R.id.action_onboarding -> {
                        OnboardingActivity.resetOnboarding(requireContext())
                        startActivity(OnboardingActivity.replayIntent(requireContext()))
                        true
                    }
                    R.id.action_about -> {
                        startActivity(Intent(requireContext(), AboutActivity::class.java))
                        true
                    }
                    else -> false
                }
            }
        }, viewLifecycleOwner, Lifecycle.State.RESUMED)
    }

    private fun performBackup(uri: Uri) {
        if (!BackupManager.writeBackup(requireContext(), uri)) {
            showSnackbar(getString(R.string.backup_failed))
            return
        }
        showSnackbar(getString(R.string.backup_saved))
    }

    private fun showSnackbar(message: String) {
        val binding = _binding ?: return
        Snackbar.make(binding.root, message, Snackbar.LENGTH_LONG).show()
    }

    // ---- Current wallpaper card -------------------------------------------------------------

    /** The kind of screen this tab is on, so the card shows that screen's wallpaper. */
    private fun currentScreenKind(): ScreenKind = ScreenDetector.currentKind(requireActivity())

    private fun setupCurrentWallpaperBanner() {
        // Falls back to the last switch on any screen, for data from before the per-screen key.
        val currentWallpaperUri =
            settingsPrefs.getString(MyWallpaperService.currentUriKey(currentScreenKind()), null)
                ?: settingsPrefs.getString("current_wallpaper_uri", null)

        if (currentWallpaperUri == null) {
            Glide.with(this).clear(binding.currentWallpaperThumbnail)
            binding.currentWallpaperThumbnail.scaleType = android.widget.ImageView.ScaleType.CENTER
            binding.currentWallpaperThumbnail.setImageResource(R.drawable.ic_image)
            binding.currentWallpaperInfo.text = getString(R.string.no_wallpaper_set)
            binding.lastSwitchTime.text = getString(R.string.last_switched_never)
            binding.goToCurrentButton.isEnabled = false
            return
        }

        val uri = Uri.parse(currentWallpaperUri)
        binding.currentWallpaperThumbnail.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
        // No fixed override: Glide sizes the decode to the full-width 16:9 preview.
        Glide.with(this)
            .load(uri)
            .centerCrop()
            .into(binding.currentWallpaperThumbnail)

        binding.currentWallpaperInfo.text = displayName(uri)
        updateLastSwitchTime()

        binding.goToCurrentButton.isEnabled = true
        binding.goToCurrentButton.setOnClickListener {
            try {
                startActivity(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "image/*")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                )
            } catch (e: Exception) {
                showSnackbar(getString(R.string.could_not_open_image))
            }
        }
    }

    /** The file's real name, not the encoded document id at the end of a SAF URI. */
    private fun displayName(uri: Uri): String {
        val name = try {
            requireContext().contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (e: Exception) {
            null
        }
        return name ?: uri.lastPathSegment?.substringAfterLast('/') ?: uri.toString()
    }

    private fun updateLastSwitchTime() {
        val lastSwitchTime = settingsPrefs.getLong(MyWallpaperService.lastSwitchKey(currentScreenKind()), 0L)
            .takeIf { it > 0L } ?: settingsPrefs.getLong("last_switch_time", 0L)
        binding.lastSwitchTime.text = if (lastSwitchTime > 0) {
            val ago = DateUtils.getRelativeTimeSpanString(
                lastSwitchTime, System.currentTimeMillis(), DateUtils.SECOND_IN_MILLIS
            )
            getString(R.string.last_switched, ago)
        } else {
            getString(R.string.last_switched_never)
        }
    }

    override fun onResume() {
        super.onResume()
        // A restore from the Albums tab may have changed settings while this tab was hidden.
        loadSettings()
        updateAutoBackupRow()
        setupCurrentWallpaperBanner()
        checkWallpaper()
    }

    private fun checkWallpaper() {
        val wallpaperInfo = WallpaperManager.getInstance(requireContext()).wallpaperInfo
        val isOurs = wallpaperInfo != null && wallpaperInfo.packageName == requireContext().packageName
        binding.setWallpaperBanner.visibility = if (isOurs) View.GONE else View.VISIBLE
    }

    override fun onDestroyView() {
        AutoBackup.unregisterStatusListener(requireContext(), autoBackupStatusListener)
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val PREFS = "wallpaper_settings"
        private const val UNIT_SECONDS = 0
        private const val UNIT_MINUTES = 1
        private const val UNIT_HOURS = 2
    }
}
