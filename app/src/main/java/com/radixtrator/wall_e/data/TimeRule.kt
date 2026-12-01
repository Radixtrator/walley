package com.radixtrator.wall_e.data

import java.io.Serializable

/**
 * Represents a time-based rule for automatically switching wallpaper albums.
 * 
 * @param id Unique identifier for the rule
 * @param ruleName User-friendly name for the rule (e.g., "Morning Vibes", "Night Mode")
 * @param startHour Hour when the rule becomes active (0-23)
 * @param startMinute Minute when the rule becomes active (0-59)
 * @param endHour Hour when the rule ends (0-23)
 * @param endMinute Minute when the rule ends (0-59)
 * @param daysOfWeek List of days when this rule is active (1=Sunday, 7=Saturday, following Calendar constants)
 * @param albumIds List of album IDs to activate when this rule triggers
 * @param isEnabled Whether this rule is currently enabled
 */
data class TimeRule(
    val id: Long,
    val ruleName: String,
    val startHour: Int,
    val startMinute: Int,
    val endHour: Int,
    val endMinute: Int,
    val daysOfWeek: List<Int> = listOf(1, 2, 3, 4, 5, 6, 7), // All days by default
    val albumIds: List<Long>,
    val isEnabled: Boolean = true
) : Serializable {
    
    /**
     * Returns formatted start time string (e.g., "6:00 AM")
     */
    fun getFormattedStartTime(): String {
        val hour12 = if (startHour == 0) 12 else if (startHour > 12) startHour - 12 else startHour
        val amPm = if (startHour < 12) "AM" else "PM"
        return String.format("%d:%02d %s", hour12, startMinute, amPm)
    }
    
    /**
     * Returns formatted end time string (e.g., "12:00 PM")
     */
    fun getFormattedEndTime(): String {
        val hour12 = if (endHour == 0) 12 else if (endHour > 12) endHour - 12 else endHour
        val amPm = if (endHour < 12) "AM" else "PM"
        return String.format("%d:%02d %s", hour12, endMinute, amPm)
    }
    
    /**
     * Returns abbreviated days string (e.g., "Mon-Fri" or "Sat, Sun")
     */
    fun getFormattedDays(): String {
        val dayNames = mapOf(
            1 to "Sun", 2 to "Mon", 3 to "Tue", 4 to "Wed", 
            5 to "Thu", 6 to "Fri", 7 to "Sat"
        )
        
        val sortedDays = daysOfWeek.sorted()
        
        // Check for common patterns
        return when {
            sortedDays == listOf(1, 2, 3, 4, 5, 6, 7) -> "Every day"
            sortedDays == listOf(2, 3, 4, 5, 6) -> "Weekdays"
            sortedDays == listOf(1, 7) -> "Weekends"
            sortedDays.size == 1 -> dayNames[sortedDays[0]] ?: ""
            else -> sortedDays.mapNotNull { dayNames[it] }.joinToString(", ")
        }
    }
    
    /** True when start and end are the same, which means the rule lasts the whole day. */
    fun isAllDay(): Boolean = startHour == endHour && startMinute == endMinute

    /**
     * Checks if the rule is currently active based on the current time and day
     */
    fun isActiveNow(calendar: java.util.Calendar = java.util.Calendar.getInstance()): Boolean {
        val currentDay = calendar.get(java.util.Calendar.DAY_OF_WEEK)
        val currentHour = calendar.get(java.util.Calendar.HOUR_OF_DAY)
        val currentMinute = calendar.get(java.util.Calendar.MINUTE)
        
        val currentTimeMinutes = currentHour * 60 + currentMinute
        val startTimeMinutes = startHour * 60 + startMinute
        val endTimeMinutes = endHour * 60 + endMinute
        val previousDay = if (currentDay == java.util.Calendar.SUNDAY) java.util.Calendar.SATURDAY else currentDay - 1

        return when {
            // Same start and end: the rule covers the whole of each selected day.
            isAllDay() -> currentDay in daysOfWeek
            // Normal time range (e.g., 6 AM to 12 PM)
            startTimeMinutes < endTimeMinutes ->
                currentDay in daysOfWeek && currentTimeMinutes in startTimeMinutes until endTimeMinutes
            // Overnight range (e.g., 10 PM to 6 AM): the part after midnight belongs to the day
            // the window started, so a Friday-night rule still runs at 2 AM on Saturday.
            else ->
                (currentTimeMinutes >= startTimeMinutes && currentDay in daysOfWeek) ||
                    (currentTimeMinutes < endTimeMinutes && previousDay in daysOfWeek)
        }
    }
}
