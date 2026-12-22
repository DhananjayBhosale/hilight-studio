package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every pattern: the in-app preview draws exactly what the renderer sends to the LEDs. */
class FullTestPatternParityTest {
    private val core = com.hilight.core.Renderer()
    private val times = (0L..9000L step 53L) + listOf(33L, 50L, 51L, 60_000L, 3_600_000L)

    private fun looks(pattern: Pattern): List<Ambient> {
        val base = Ambient(pattern = pattern, color = 0xFF7C4DFF.toInt(), secondColor = 0xFF00E5FF.toInt())
        val perLed = listOf(0xFFFF1744, 0xFFFF6D00, 0xFFFFD600, 0xFF00E676,
            0xFF00E5FF, 0xFF2979FF, 0xFF7C4DFF, 0xFFFFFFFF).map { it.toInt() }
        val out = mutableListOf<Ambient>()
        for (speed in listOf(150, 2500, 8000)) for (brightness in listOf(0.05f, 0.7f, 1f)) {
            out += base.copy(speedMs = speed, brightness = brightness)
        }
        when (pattern) {
            Pattern.RAINBOW -> out += listOf(base.copy(rainbowSpread = false), base.copy(rainbowSpread = true))
            Pattern.CUSTOM -> for (rot in listOf(0, 50, 51, 500, 4000)) out += base.copy(perLed = perLed, rotateMs = rot)
            Pattern.RANDOM -> for (smooth in listOf(true, false)) for (each in listOf(true, false)) {
                out += base.copy(randomSmooth = smooth, randomPerLed = each, randomIntervalMs = 700, randomSaturation = 0.4f)
            }
            else -> Unit
        }
        return out
    }

    @Test
    fun `every pattern previews exactly what the LEDs show`() {
        val bad = mutableListOf<String>()
        var checked = 0
        // RANDOM is excluded: the device draws real random colours, the preview a stand-in.
        for (pattern in Pattern.entries - Pattern.RANDOM) for (look in looks(pattern)) for (t in times) {
            val device = core.frame(look.toJson(), t, LED_COUNT)
            val preview = Renderer.frame(pattern, t, look)
            checked++
            // Exact for every pattern: RAINBOW's preview now uses the renderer's own hue maths
            // (this test found it off by 1 in 35 of 31,850 frames before).
            val tolerance = 0
            val differs = device.indices.any { i -> listOf(24, 16, 8, 0).any { sh ->
                kotlin.math.abs(((device[i] ushr sh) and 255) - ((preview[i] ushr sh) and 255)) > tolerance } }
            if (differs) {
                val i = device.indices.first { device[it] != preview[it] }
                bad += "$pattern speed=${look.speedMs} bright=${look.brightness} spread=${look.rainbowSpread} rot=${look.rotateMs} smooth=${look.randomSmooth} perLed=${look.randomPerLed} t=$t led$i device=%08x preview=%08x".format(device[i], preview[i])
            }
        }
        val byPattern = bad.groupBy { it.substringBefore(' ') }.mapValues { it.value.size }
        assertEquals("mismatches by pattern $byPattern of $checked frames; first: ${bad.take(3)} random: ${bad.filter { it.startsWith("RANDOM") }.take(4)}", 0, bad.size)
    }

    @Test
    fun `every look survives the saved-preferences round trip`() {
        for (pattern in Pattern.entries) for (look in looks(pattern)) {
            assertEquals(look, Ambient.fromJson(look.toPrefsJson()))
        }
    }

    @Test
    fun `off is always dark and brightness only scales RGB`() {
        for (t in times) assertTrue(Renderer.frame(Pattern.OFF, t, Ambient()).all { it and 0xFFFFFF == 0 })
        val full = core.frame(Ambient(pattern = Pattern.SOLID, color = 0xFFC86432.toInt(), brightness = 1f).toJson(), 0, LED_COUNT)
        val half = core.frame(Ambient(pattern = Pattern.SOLID, color = 0xFFC86432.toInt(), brightness = 0.5f).toJson(), 0, LED_COUNT)
        for (i in 0 until LED_COUNT) for (shift in listOf(16, 8, 0)) {
            val f = (full[i] ushr shift) and 255; val h = (half[i] ushr shift) and 255
            assertTrue("led $i shift $shift: $f vs $h", kotlin.math.abs(f / 2 - h) <= 1)
        }
    }
}
