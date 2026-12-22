package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FAIL-11 (G-20): with a monochrome system theme (seed #333333) Style ▸ Per-LED ▸ Wallpaper turned
 * all eight LEDs pure red, because a grey seed's hue reads as 0 and was pushed to full saturation.
 */
class WallpaperLedColoursTest {

    private fun rgb(c: Int) = Triple(c shr 16 and 0xFF, c shr 8 and 0xFF, c and 0xFF)
    private fun isRed(c: Int) = rgb(c).let { (r, g, b) -> r > 200 && g < 60 && b < 60 }

    @Test
    fun `grey seeds give white LEDs, never red`() {
        // Primary, secondary and tertiary of a monochrome scheme: greys only.
        val colours = wallpaperLedColoursFrom(listOf(0xFF333333.toInt(), 0xFF5E5E5E.toInt(), 0xFFC6C6C6.toInt()))
        assertEquals(LED_COUNT, colours.size)
        colours.forEach { assertEquals("white at full value", 0xFFFFFFFF.toInt(), it) }
    }

    @Test
    fun `coloured seeds still give eight saturated LEDs in the wallpaper's family`() {
        val colours = wallpaperLedColoursFrom(listOf(0xFF3F51B5.toInt(), 0xFF009688.toInt(), 0xFF8E24AA.toInt()))
        assertEquals(LED_COUNT, colours.size)
        assertTrue("all differ", colours.toSet().size > 1)
        colours.forEach { c ->
            val (r, g, b) = rgb(c)
            assertEquals("full value", 255, maxOf(r, g, b))
            assertEquals("full saturation", 0, minOf(r, g, b))
            assertTrue("no stray red", !isRed(c))
        }
    }

    @Test
    fun `the pale secondary of a colourful dark theme keeps its hue`() {
        // Material's own baseline dark scheme: primary, secondary, tertiary.
        val colours = wallpaperLedColoursFrom(listOf(0xFFD0BCFF.toInt(), 0xFFCCC2DC.toInt(), 0xFFEFB8C8.toInt()))
        colours.forEach { c ->
            val (r, g, b) = rgb(c)
            assertEquals("no washed-out LED", 0, minOf(r, g, b))
        }
    }

    @Test
    fun `a nearly grey seed beside coloured ones is white, not red`() {
        val colours = wallpaperLedColoursFrom(listOf(0xFFC8BFBF.toInt(), 0xFF1E88E5.toInt(), 0xFF43A047.toInt()))
        assertEquals(0xFFFFFFFF.toInt(), colours.first())
    }

    @Test
    fun `a grey seed beside coloured ones fades to white instead of red`() {
        val colours = wallpaperLedColoursFrom(listOf(0xFF444444.toInt(), 0xFF1E88E5.toInt(), 0xFF43A047.toInt()))
        assertEquals("the grey seed's own LED is white", 0xFFFFFFFF.toInt(), colours.first())
        colours.forEach { assertTrue("no stray red", !isRed(it)) }
        assertTrue("the coloured seeds still show", colours.any { rgb(it).let { (r, g, b) -> b == 255 && r < 100 } })
    }
}
