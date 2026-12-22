package com.hilight.core

import com.hilight.studio.Ambient
import com.hilight.studio.AmbientWindow
import com.hilight.studio.Bridge
import com.hilight.studio.Pattern
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * NIT-8 (G-24): Style ▸ Solid #FF1744 at the always-on slider's old minimum (4%) left the LEDs
 * dark, because the renderer counts a frame with R+G+B of 12 or less as dark; 6% lit. The app now
 * keeps always-on brightness at 5% or more, like the rule sliders, and lifts looks saved lower.
 */
class AmbientBrightnessFloorTest {

    private var now = 100_000L

    private class Io : LightsBackend.SessionIo {
        var lit = 0
        override fun open(priority: Int) = true
        override fun close() = true
        override fun set(ids: IntArray, colors: IntArray): Boolean {
            if (FrameVisibility.isVisible(colors)) lit++
            return true
        }
    }

    /** Renders [ambient] the way Store sends it, with an open window, and counts visible frames. */
    private fun litFrames(ambient: Ambient, rawBrightness: Double? = null): Int {
        val io = Io()
        val lights = LightsBackend(io, intArrayOf(1, 2, 3, 4, 5, 6, 7, 8), 33, { now }, { })
        repeat(LightsBackend.MAX_CLEANUP_BORROWS) {
            lights.forceBlack()
            now += LightsBackend.CLEANUP_RETRY_MS
        }
        val engine = Engine(lights) { now }
        val doc = JSONObject(Bridge.stateJson(true, 0, ambient, null, 30_000, arm = false,
            ambientWindow = AmbientWindow(now, now + 30_000)))
        rawBrightness?.let { doc.getJSONObject("ambient").put("brightness", it) }
        engine.setState(doc.toString())
        repeat(5) {
            now += 33
            engine.tickForTest(0, now)
        }
        return io.lit
    }

    private val red = Ambient(pattern = Pattern.SOLID, color = 0xFFFF1744.toInt(), brightness = 0.7f)

    @Test
    fun `the old minimum showed nothing for a saturated colour`() {
        assertEquals("4% of #FF1744 is below the renderer's visibility floor", 0,
            litFrames(red, rawBrightness = 0.04))
    }

    @Test
    fun `the new minimum lights it, and lower saved looks are lifted to it`() {
        assertTrue(litFrames(red.copy(brightness = Ambient.MIN_BRIGHTNESS)) > 0)
        // A look saved at the old 2% (prefs, a preset, an import) loads at the minimum.
        val saved = red.copy(brightness = 0.02f).toPrefsJson()
        val loaded = Ambient.fromJson(saved)
        assertEquals(Ambient.MIN_BRIGHTNESS, loaded.brightness)
        assertTrue(litFrames(loaded) > 0)
        // And the document never carries less, whatever the look holds.
        assertTrue(litFrames(red.copy(brightness = 0.04f)) > 0)
        assertEquals(0.05, red.copy(brightness = 0.02f).toJson().getDouble("brightness"), 1e-6)
    }
}
