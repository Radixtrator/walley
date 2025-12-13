package com.radixtrator.wall_e.data

data class LocationRule(
    val id: Long,
    val locationName: String,
    val latitude: Double,
    val longitude: Double,
    val triggerOnArrive: Boolean,
    val albumIds: List<Long>
)