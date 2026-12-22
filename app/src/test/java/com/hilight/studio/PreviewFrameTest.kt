package com.hilight.studio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The on-screen preview of a custom look matches what the lights do, including its rotation. */
class PreviewFrameTest {
    private val core = com.hilight.core.Renderer()
    private val palette = intArrayOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt(), 0xFFFFFFFF.toInt(),
        0xFFFF00FF.toInt(), 0xFF00FFFF.toInt(), 0xFFFFFF00.toInt(), 0xFF808080.toInt())

    @Test
    fun `a custom look's preview rotates exactly like the lights`() {
        for (rotate in listOf(0, 49, 50, 51, 200, 2000)) for (brightness in listOf(0.4f, 1f)) {
            val look = Ambient(pattern = Pattern.CUSTOM, perLed = palette.toList(), rotateMs = rotate, brightness = brightness)
            for (time in (0L..9000L step 47L) + listOf(60_000L, 8_000_000_000L)) {
                assertArrayEquals("rotate=$rotate brightness=$brightness time=$time",
                    core.frame(look.toJson(), time, LED_COUNT), Renderer.frame(Pattern.CUSTOM, time, look))
            }
        }
    }

    @Test
    fun `a look drawn once is one that never changes`() {
        for (pattern in Pattern.entries) for (rotate in listOf(0, 50, 51, 400)) {
            val look = Ambient(pattern = pattern, perLed = palette.toList(), rotateMs = rotate, speedMs = 1000)
            val first = Renderer.frame(pattern, 0L, look)
            val changes = (0L..6000L step 37L).any { !Renderer.frame(pattern, it, look).contentEquals(first) }
            if (Renderer.isStatic(pattern, look)) {
                assertFalse("$pattern rotate=$rotate is drawn once but changes", changes)
            }
        }
        for (pattern in listOf(Pattern.OFF, Pattern.SOLID, Pattern.GRADIENT)) {
            assertTrue(Renderer.isStatic(pattern, Ambient(pattern = pattern)))
        }
        assertTrue(Renderer.isStatic(Pattern.CUSTOM, Ambient(pattern = Pattern.CUSTOM, rotateMs = 50)))
        assertFalse(Renderer.isStatic(Pattern.CUSTOM, Ambient(pattern = Pattern.CUSTOM, rotateMs = 51)))
        assertFalse(Renderer.isStatic(Pattern.BREATHE, Ambient(pattern = Pattern.BREATHE)))
    }
}
