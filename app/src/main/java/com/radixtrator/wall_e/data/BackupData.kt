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

/** Nullable mirror of [BackupSettings] for validating backups. */
internal class BackupSettingsDto(
    val intervalValue: Int? = null,
    val intervalUnit: Int? = null,
    val randomOrder: Boolean? = null,
    val doubleTapEnabled: Boolean? = null,
    val blurLockscreen: Boolean? = null,
    val blurStrength: Int? = null,
    val rulePriority: Int? = null
) {
    fun toSettings(): BackupSettings {
        val d = BackupSettings()
        return BackupSettings(
            intervalValue = intervalValue?.takeIf { it > 0 } ?: d.intervalValue,
            intervalUnit = intervalUnit?.takeIf { it in 0..2 } ?: d.intervalUnit,
            randomOrder = randomOrder ?: d.randomOrder,
            doubleTapEnabled = doubleTapEnabled ?: d.doubleTapEnabled,
            blurLockscreen = blurLockscreen ?: d.blurLockscreen,
            // The slider steps by 5 and throws on any other value.
            blurStrength = blurStrength?.coerceIn(0, 100)?.let { it / 5 * 5 } ?: d.blurStrength,
            rulePriority = rulePriority?.takeIf { it in 0..1 } ?: d.rulePriority
        )
    }
}
