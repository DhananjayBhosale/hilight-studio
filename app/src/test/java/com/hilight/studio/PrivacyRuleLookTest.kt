package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Test

/** Test on a gradient privacy rule sends both colours, as the card strip shows them. */
class PrivacyRuleLookTest {
    @Test
    fun `the look carries both gradient colours and the timing`() {
        val rule = PrivacyRule.default(PrivacyActivity.CAMERA, "com.example.cam", "Cam").copy(
            pattern = Pattern.GRADIENT, color = 0xFF112233.toInt(), secondColor = 0xFF445566.toInt(),
            speedMs = 1_300, brightness = 0.6f,
        )
        val look = rule.effectiveLook()
        assertEquals(Pattern.GRADIENT, look.pattern)
        assertEquals(0xFF112233.toInt(), look.color)
        assertEquals(0xFF445566.toInt(), look.secondColor)
        assertEquals(1_300, look.speedMs)
        assertEquals(0.6f, look.brightness)
    }
}

/** Switching microphone and camera keeps a colour the user picked, and follows the default otherwise. */
class PrivacyActivitySwitchTest {
    private val mic = PrivacyRule.default(PrivacyActivity.MICROPHONE, "com.example.a", "A")

    @Test
    fun `a picked colour stays when the activity changes`() {
        val picked = mic.copy(color = 0xFF123456.toInt())
        assertEquals(0xFF123456.toInt(), picked.withActivity(PrivacyActivity.CAMERA).color)
    }

    @Test
    fun `the default colour follows the new activity`() {
        assertEquals(
            PrivacyRule.default(PrivacyActivity.CAMERA).color,
            mic.withActivity(PrivacyActivity.CAMERA).color,
        )
    }
}
