package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DurationInputTest {

    @Test
    fun `rejects blank malformed and non finite values`() {
        val invalid = listOf("", "  ", "seconds", "1.2.3", "NaN", "Infinity", "-Infinity")

        invalid.forEach { assertNull(it, parseDurationSeconds(it, 150, 8_000)) }
    }

    @Test
    fun `accepts dot comma whitespace and millisecond precision`() {
        assertEquals(3370, parseDurationSeconds("3.37", 150, 8_000))
        assertEquals(2500, parseDurationSeconds(" 2,5 ", 150, 8_000))
        assertEquals(301, parseDurationSeconds("0.3006", 150, 8_000))
    }

    @Test
    fun `refuses input outside the active range instead of saving another value`() {
        listOf("99", "8.001", "0.149", "0", "-1", "1e12", "1e308").forEach {
            assertNull(it, parseDurationSeconds(it, 150, 8_000))
        }
        assertEquals(150, parseDurationSeconds("0.15", 150, 8_000))
        assertEquals(8_000, parseDurationSeconds("8", 150, 8_000))
    }

    @Test
    fun `the range line names limits the field accepts`() {
        listOf(150 to 8_000, 5_000 to 300_000, 1_000 to 60_000).forEach { (min, max) ->
            assertEquals(min, parseDurationSeconds(secondsText(min.toFloat()), min, max))
            assertEquals(max, parseDurationSeconds(secondsText(max.toFloat()), min, max))
        }
        assertEquals("60", secondsText(60_000f))
    }

    @Test
    fun `rejects an invalid range`() {
        assertNull(parseDurationSeconds("1", 2_000, 1_000))
    }
}
