package com.hilight.studio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewRendererTest {

    @Test
    fun `hue wraps instead of going negative`() {
        // N-20: a negative phase made a negative hue and a corrupt ARGB value.
        assertEquals(Renderer.hsv(330f), Renderer.hsv(-30f))
        assertEquals(Renderer.hsv(30f), Renderer.hsv(390f))
    }

    @Test
    fun `a negative time draws the first frame`() {
        val cfg = Ambient(pattern = Pattern.RAINBOW)
        assertArrayEquals(
            Renderer.frame(Pattern.RAINBOW, 0, cfg),
            Renderer.frame(Pattern.RAINBOW, -5_000, cfg),
        )
    }

    @Test
    fun `custom rotation follows the renderer at the 50 and 51 ms boundary`() {
        // Finding 11: the preview ignored rotation entirely.
        val colors = List(LED_COUNT) { 0xFF000000.toInt() or (it + 1) }
        val still = Ambient(pattern = Pattern.CUSTOM, perLed = colors, rotateMs = 50)
        assertArrayEquals(Renderer.frame(Pattern.CUSTOM, 0, still), Renderer.frame(Pattern.CUSTOM, 5_000, still))
        assertTrue(Renderer.isStatic(Pattern.CUSTOM, still))

        val turning = still.copy(rotateMs = 51)
        assertFalse(Renderer.isStatic(Pattern.CUSTOM, turning))
        val first = Renderer.frame(Pattern.CUSTOM, 0, turning)
        val next = Renderer.frame(Pattern.CUSTOM, 51, turning)
        // One step later every LED shows its right-hand neighbour's colour, as Renderer.java does.
        for (i in 0 until LED_COUNT) assertEquals(first[(i + 1) % LED_COUNT], next[i])
        assertArrayEquals(first, Renderer.frame(Pattern.CUSTOM, 51L * LED_COUNT, turning))
    }

    @Test
    fun `smooth random fades between steps and plain random holds`() {
        val smooth = Ambient(pattern = Pattern.RANDOM, randomIntervalMs = 1_000, randomSmooth = true)
        val start = Renderer.frame(Pattern.RANDOM, 0, smooth)
        val half = Renderer.frame(Pattern.RANDOM, 500, smooth)
        val nextStep = Renderer.frame(Pattern.RANDOM, 1_000, smooth)
        assertFalse(start.contentEquals(half))
        assertFalse(half.contentEquals(nextStep))
        // Just before the step it has almost reached the next colours.
        val almost = Renderer.frame(Pattern.RANDOM, 999, smooth)
        for (i in 0 until LED_COUNT) {
            for (shift in intArrayOf(16, 8, 0)) {
                val a = (almost[i] shr shift) and 0xFF
                val b = (nextStep[i] shr shift) and 0xFF
                assertTrue(kotlin.math.abs(a - b) <= 2)
            }
        }

        val plain = smooth.copy(randomSmooth = false)
        assertArrayEquals(Renderer.frame(Pattern.RANDOM, 0, plain), Renderer.frame(Pattern.RANDOM, 999, plain))
    }

    @Test
    fun `only looks that never change are drawn once`() {
        val cfg = Ambient()
        listOf(Pattern.OFF, Pattern.SOLID, Pattern.GRADIENT).forEach {
            assertTrue(it.name, Renderer.isStatic(it, cfg))
        }
        Pattern.entries.filter { it !in setOf(Pattern.OFF, Pattern.SOLID, Pattern.GRADIENT, Pattern.CUSTOM) }
            .forEach { assertFalse(it.name, Renderer.isStatic(it, cfg)) }
    }
}
