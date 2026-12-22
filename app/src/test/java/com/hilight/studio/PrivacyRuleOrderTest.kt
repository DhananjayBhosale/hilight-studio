package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Test

/** Saving a privacy rule keeps its card where it was; only a new rule goes to the end. */
class PrivacyRuleOrderTest {
    private val mic = PrivacyRule.default(PrivacyActivity.MICROPHONE, "com.example.a", "A")
    private val camera = PrivacyRule.default(PrivacyActivity.CAMERA, "com.example.b", "B")

    private fun save(list: List<PrivacyRule>, rule: PrivacyRule, replacing: PrivacyRule? = null) =
        replaceInPlace(list, setOfNotNull(replacing?.id, rule.id), rule) { it.id }

    @Test
    fun `switching the first rule off keeps it first`() {
        val off = mic.copy(enabled = !mic.enabled)
        assertEquals(listOf(off, camera), save(listOf(mic, camera), off, replacing = mic))
    }

    @Test
    fun `an edit that changes the activity stays in the same slot`() {
        val moved = mic.copy(activity = PrivacyActivity.CAMERA, pkg = "com.example.c")
        assertEquals(listOf(moved, camera), save(listOf(mic, camera), moved, replacing = mic))
    }

    @Test
    fun `a new rule is appended`() {
        val fresh = PrivacyRule.default(PrivacyActivity.CAMERA, "com.example.c", "C")
        assertEquals(listOf(mic, camera, fresh), save(listOf(mic, camera), fresh))
    }
}
