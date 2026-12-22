package com.hilight.core

import com.hilight.studio.AlertSource
import com.hilight.studio.Ambient
import com.hilight.studio.AppRule
import com.hilight.studio.Bridge
import com.hilight.studio.LED_COUNT
import com.hilight.studio.Pattern
import com.hilight.studio.PrivacyActivity
import com.hilight.studio.PrivacyRule
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Random

/** What a Test button sends, drawn by the real renderer, against what the real alert sends. */
class TestLooksLikeAlertTest {

    private fun frames(cfg: JSONObject): IntArray {
        val renderer = Renderer(Random(7))
        return (0L..6_000L step 50).flatMap { renderer.frame(cfg, it, LED_COUNT).toList() }.toIntArray()
    }

    private fun test(look: Ambient) = Bridge.lookAlertJson(1L, look, 10_000, AlertSource.PREVIEW)

    @Test
    fun `a microphone or camera test draws every pattern as the real light does`() {
        // Gradient was tested as one colour, and random colours three times too fast.
        PrivacyRule.selectablePatterns.forEach { pattern ->
            val rule = PrivacyRule.default(PrivacyActivity.CAMERA)
                .copy(pattern = pattern, speedMs = 1_700, brightness = 0.6f)
            assertArrayEquals(pattern.key, frames(rule.toRendererJson()), frames(test(rule.effectiveLook())))
        }
    }

    @Test
    fun `a rule with a random colour gets a new one each time and keeps its own look`() {
        val colours = listOf(0xFFFF0000.toInt(), 0xFF0000FF.toInt())
        val next = colours.iterator()
        val rule = AppRule(pkg = "com.example", label = "Example", pattern = Pattern.WAVE, randomColor = true)
        colours.forEach { assertEquals(rule.effectiveLook(it), rule.litLook { next.next() }) }
        val fixed = rule.copy(randomColor = false)
        assertEquals(fixed.effectiveLook(), fixed.litLook { error("no random colour asked for") })
    }
}
