package com.radixtrator.wall_e.data

import java.io.Serializable

data class LocationRule(
    val id: Long,
    val locationName: String,
    val latitude: Double,
    val longitude: Double,
    val triggerOnArrive: Boolean,
    val albumIds: List<Long>,
    val radiusMeters: Float = 100f,  // Default 100 meters
    val isEnabled: Boolean = true     // Individual rule enable/disable
) : Serializable
