package com.radixtrator.wall_e.data

import java.io.Serializable

/**
 * Container for all app data that can be backed up and restored.
 */
data class BackupData(
    val version: Int = CURRENT_VERSION,
    val timestamp: Long = System.currentTimeMillis(),
    val albums: List<Album> = emptyList(),
    val locationRules: List<LocationRule> = emptyList(),
    val timeRules: List<TimeRule> = emptyList(),
    val settings: BackupSettings = BackupSettings()
) : Serializable {
    
    companion object {
        const val CURRENT_VERSION = 1
    }
}

/**
 * All user settings that can be backed up.
 */
data class BackupSettings(
    val intervalValue: Int = 5,
    val intervalUnit: Int = 1, // 0=seconds, 1=minutes, 2=hours
    val randomOrder: Boolean = false,
    val doubleTapEnabled: Boolean = true,
    val blurLockscreen: Boolean = false,
    val blurStrength: Int = 50,
    val rulePriority: Int = 0 // 0=location first, 1=time first
) : Serializable
