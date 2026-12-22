package com.hilight.studio

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ColourPickerTest {
    /** Not one of the ten. */
    private val custom = 0xFF12AB9F.toInt()

    private val look = Ambient(
        pattern = Pattern.CUSTOM, color = custom, secondColor = custom,
        perLed = List(LED_COUNT) { custom - it },
    )

    @Test
    fun `the ten colours have ten names and any other is custom`() {
        assertEquals(10, PRESET_COLORS.size)
        assertEquals(10, PRESET_COLORS.map(::colourNameRes).toSet().size)
        assertEquals(R.string.colour_red, colourNameRes(0xFFFF1744.toInt()))
        assertEquals(R.string.colour_white, colourNameRes(0xFFFFFFFF.toInt()))
        assertEquals(R.string.colour_light_pink, colourNameRes(0xFFFF80AB.toInt()))
        assertEquals(R.string.colour_custom, colourNameRes(custom))
    }

    @Test
    fun `a custom colour survives saving, a restart and preset export and import`() {
        // Through text, as preferences and an exported document store it.
        assertEquals(look, Ambient.fromJson(JSONObject(look.toPrefsJson().toString())))
        val exported = JSONArray().put(Preset("Mine", look).toJson()).toString(2)
        assertEquals(Preset("Mine", look), Preset.fromJson(JSONArray(exported).getJSONObject(0)))
    }

    @Test
    fun `a custom colour survives a rule backup and a privacy rule`() {
        val rule = AppRule(pkg = "com.example.chat", label = "Chat", color = custom, look = look)
        assertEquals(listOf(rule), RuleBackup.decode(RuleBackup.encode(listOf(rule))))
        val privacy = PrivacyRule(PrivacyActivity.CAMERA, color = custom, secondColor = custom)
        assertEquals(privacy, PrivacyRule.fromJson(JSONObject(privacy.toPrefsJson().toString())))
    }

    @Test
    fun `from white or grey the hue bar jumps to the full colour`() {
        assertEquals(1f, saturationForHue(0xFFFFFFFF.toInt(), 0f))
        assertEquals(1f, saturationForHue(0xFF808080.toInt(), 0f))
        assertEquals(0.4f, saturationForHue(0xFFFF9999.toInt(), 0.4f))
    }

    @Test
    fun `the colour box maps its corners and holds a drag that leaves it`() {
        assertEquals(0f to 1f, colourBoxPick(0f, 0f, 200f, 200f))
        assertEquals(180f to 0.5f, colourBoxPick(100f, 100f, 200f, 200f))
        assertEquals(359f to 0f, colourBoxPick(500f, 500f, 200f, 200f))
        assertEquals(0f to 1f, colourBoxPick(-50f, -50f, 200f, 200f))
    }

    @Test
    fun `rotation time moves in tenths of a second from a tenth to two seconds`() {
        assertEquals(100, Renderer.rotateMsFromSlider(100f))
        assertEquals(300, Renderer.rotateMsFromSlider(347f))
        assertEquals(400, Renderer.rotateMsFromSlider(351f))
        assertEquals(2_000, Renderer.rotateMsFromSlider(2_000f))
        // The slowest and fastest positions both rotate.
        assertEquals(false, Renderer.isStatic(Pattern.CUSTOM, Ambient(rotateMs = Renderer.rotateMsFromSlider(0f))))
    }
}
