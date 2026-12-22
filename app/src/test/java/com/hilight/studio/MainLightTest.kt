package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class MainLightTest {
    private fun light(
        connected: Boolean = true,
        enabled: Boolean = true,
        suppressed: Boolean = false,
        resting: Boolean = false,
        pattern: Pattern = Pattern.BREATHE,
        timedOut: Boolean = false,
    ) = mainLight(connected, enabled, suppressed, resting, pattern, timedOut)

    @Test
    fun `an Off style is rules only and never auto-off`() {
        assertEquals(MainLight.RULES_ONLY, light(pattern = Pattern.OFF, timedOut = true))
        assertEquals(MainLight.AUTO_OFF, light(timedOut = true))
        assertEquals(MainLight.LIT, light())
    }

    @Test
    fun `light again is never offered while the lights are held dark for a reason`() {
        assertEquals(MainLight.RESTING, light(resting = true, timedOut = true))
        assertEquals(MainLight.PAUSED, light(suppressed = true, resting = true, timedOut = true))
        assertEquals(MainLight.OFF, light(enabled = false, suppressed = true, timedOut = true))
        assertEquals(MainLight.NOT_CONNECTED, light(connected = false, enabled = false))
    }

    @Test
    fun `the window Store opened wins over a status read before it`() {
        val stale = HelperStatus(alive = true, ambientHeld = true)
        assertEquals(31_000L, mainStyleLitUntil(stale, windowUntil = 31_000L, readAt = 1_000L))
        // Nor can an old read stretch a window that has just ended.
        val lagging = HelperStatus(alive = true, ambientRemainingMs = 900)
        assertEquals(31_000L, mainStyleLitUntil(lagging, windowUntil = 31_000L, readAt = 31_100L))
    }

    @Test
    fun `without a window the renderer's own countdown is used`() {
        val running = HelperStatus(alive = true, ambientRemainingMs = 12_000)
        assertEquals(17_000L, mainStyleLitUntil(running, windowUntil = 0L, readAt = 5_000L))
        assertEquals(0L, mainStyleLitUntil(running.copy(ambientHeld = true), 0L, 5_000L))
    }

    @Test
    fun `tile subtitle names the state`() {
        fun subtitle(l: MainLight, s: Suppression? = null) = tileSubtitle(l, s, Pattern.COMET)
        assertEquals(R.string.tile_no_renderer, subtitle(MainLight.NOT_CONNECTED, Suppression.QUIET_HOURS))
        assertEquals(Suppression.QUIET_HOURS.shortRes, subtitle(MainLight.PAUSED, Suppression.QUIET_HOURS))
        assertEquals(R.string.tile_off, subtitle(MainLight.OFF))
        assertEquals(R.string.tile_resting, subtitle(MainLight.RESTING))
        assertEquals(R.string.live_rules_only, subtitle(MainLight.RULES_ONLY))
        assertEquals(R.string.tile_timed_out, subtitle(MainLight.AUTO_OFF))
        assertEquals(Pattern.COMET.labelRes, subtitle(MainLight.LIT))
    }

    @Test
    fun `one tile tap lights again after auto-off and opens Setup when not connected`() {
        assertEquals(TileTap.LIGHT_AGAIN, tileTap(MainLight.AUTO_OFF))
        assertEquals(TileTap.OPEN_SETUP, tileTap(MainLight.NOT_CONNECTED))
        listOf(MainLight.OFF, MainLight.PAUSED, MainLight.RESTING, MainLight.RULES_ONLY, MainLight.LIT)
            .forEach { assertEquals(TileTap.TOGGLE, tileTap(it)) }
    }

    @Test
    fun `using a tried effect keeps the brightness`() {
        val mine = Ambient(pattern = Pattern.SOLID, color = 0xFF112233.toInt(), brightness = 0.3f, speedMs = 4000)
        val used = mine.withEffect(effectLook(Pattern.COMET, 0xFF00E5FF.toInt()))
        assertEquals(
            mine.copy(pattern = Pattern.COMET, color = 0xFF00E5FF.toInt(), speedMs = EFFECT_SPEED_MS),
            used,
        )
    }

    @Test
    fun `rainbow and random keep the user's colour and play as tried`() {
        val mine = Ambient(
            color = 0xFF112233.toInt(), rainbowSpread = false, randomPerLed = false,
            randomSmooth = false, randomSaturation = 0.2f,
        )
        val rainbow = mine.withEffect(effectLook(Pattern.RAINBOW, 0xFFFFFFFF.toInt()))
        assertEquals(mine.color, rainbow.color)
        assertEquals(true, rainbow.rainbowSpread)
        // The same options the tile's alert document carries.
        val tried = Bridge.alertJson(
            1L, Pattern.RANDOM, 0xFFFFFFFF.toInt(), 4_000, EFFECT_SPEED_MS, 1f, AlertSource.PREVIEW,
        )
        val random = mine.withEffect(effectLook(Pattern.RANDOM, 0xFFFFFFFF.toInt())).toJson()
        listOf("randomIntervalMs", "randomPerLed", "randomSmooth").forEach {
            assertEquals(it, tried.get(it), random.get(it))
        }
    }

    @Test
    fun `a chat rule is told apart from its app's rule`() {
        val join = { app: String, chat: String -> "$app › $chat" }
        val chat = liveRuleTitle("QA Notifier", "QA Meera", join)
        assertEquals("QA Notifier › QA Meera", chat)
        assertEquals("QA Notifier", liveRuleTitle("QA Notifier", null, join))
        assertEquals("QA Notifier", liveRuleTitle("QA Notifier", " ", join))
        assertNotEquals(chat, liveRuleTitle("QA Notifier", null, join))
    }
}
