package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FullTestQuietScheduleTest {
    @Test
    fun `encode then decode returns the same week for random schedules`() {
        val rnd = Random(7)
        repeat(500) {
            val week = List(7) { QuietDay(rnd.nextBoolean(), rnd.nextInt(1440), rnd.nextInt(1440)) }
            assertEquals(week, decodeQuietDays(encodeQuietDays(week), QuietDay()))
        }
    }

    @Test
    fun `a window covers exactly its minutes, start included and end excluded, across midnight`() {
        val week = List(7) { QuietDay(true, 22 * 60, 6 * 60) }
        for (day in 0..6) {
            assertTrue(isQuietAt(week, day, 22 * 60)); assertTrue(isQuietAt(week, day, 1439))
            assertTrue(isQuietAt(week, day, 0)); assertTrue(isQuietAt(week, day, 6 * 60 - 1))
            assertFalse(isQuietAt(week, day, 6 * 60)); assertFalse(isQuietAt(week, day, 21 * 60 + 59))
        }
    }

    @Test
    fun `out-of-range input is never quiet and garbage falls back`() {
        val week = List(7) { QuietDay(true, 0, 1439) }
        assertFalse(isQuietAt(week, -1, 10)); assertFalse(isQuietAt(week, 7, 10))
        assertFalse(isQuietAt(week, 0, -1)); assertFalse(isQuietAt(week, 0, 1440))
        assertFalse(isQuietAt(week.take(6), 0, 10))
        val fb = QuietDay(false, 1, 2)
        for (bad in listOf(null, "", "1,0,0", "x;y", List(7) { "1,0,1440" }.joinToString(";"), List(7) { "2,0,1" }.joinToString(";")))
            assertEquals(List(7) { fb }, decodeQuietDays(bad, fb))
    }
}
