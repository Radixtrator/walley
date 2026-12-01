package com.radixtrator.wall_e.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class TimeRuleTest {

    private fun rule(sh: Int, eh: Int, days: List<Int>) =
        TimeRule(1, "r", sh, 0, eh, 0, days, listOf(1L))

    private fun at(day: Int, hour: Int): Calendar = Calendar.getInstance().apply {
        // 2026-11-29 is a Sunday; add (day - 1) days to land on the wanted weekday.
        set(2026, Calendar.NOVEMBER, 29, hour, 30, 0)
        add(Calendar.DAY_OF_MONTH, day - Calendar.SUNDAY)
        check(get(Calendar.DAY_OF_WEEK) == day)
    }

    @Test
    fun `friday overnight rule still runs after midnight on saturday`() {
        val r = rule(22, 6, listOf(Calendar.FRIDAY))
        assertTrue(r.isActiveNow(at(Calendar.FRIDAY, 23)))
        assertTrue(r.isActiveNow(at(Calendar.SATURDAY, 2)))
        assertFalse(r.isActiveNow(at(Calendar.SATURDAY, 23)))
    }

    @Test
    fun `saturday-only overnight rule does not fire in friday night's tail`() {
        val r = rule(22, 6, listOf(Calendar.SATURDAY))
        assertFalse(r.isActiveNow(at(Calendar.SATURDAY, 2)))
        assertTrue(r.isActiveNow(at(Calendar.SUNDAY, 2)))
    }

    @Test
    fun `saturday overnight wraps into sunday`() {
        assertTrue(rule(22, 6, listOf(Calendar.SATURDAY)).isActiveNow(at(Calendar.SUNDAY, 5)))
    }

    @Test
    fun `equal start and end means all day`() {
        val r = rule(8, 8, listOf(Calendar.MONDAY))
        assertTrue(r.isActiveNow(at(Calendar.MONDAY, 3)))
        assertTrue(r.isActiveNow(at(Calendar.MONDAY, 20)))
        assertFalse(r.isActiveNow(at(Calendar.TUESDAY, 3)))
    }

    @Test
    fun `daytime rule respects bounds`() {
        val r = rule(9, 17, listOf(Calendar.MONDAY))
        assertTrue(r.isActiveNow(at(Calendar.MONDAY, 9)))
        assertFalse(r.isActiveNow(at(Calendar.MONDAY, 17)))
        assertFalse(r.isActiveNow(at(Calendar.MONDAY, 8)))
    }
}
