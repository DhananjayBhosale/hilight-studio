package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Test

/** The rule editor's saved state (activity recreated by a font or language change) round-trips. */
class RuleEditorSaveTest {

    private val draft = AppRule(
        pkg = "com.example.chat",
        label = "Chat",
        enabled = false,
        trigger = Trigger.FOREGROUND,
        pattern = Pattern.BREATHE,
        randomColor = false,
        color = 0xFF123456.toInt(),
        durationMs = 12_000,
        speedMs = 1_200,
        brightness = 0.4f,
        onlyWhenScreenOff = true,
        onlyWhenFaceDown = true,
        keyword = "urgent",
        conversationKey = "shortcut-1",
        conversationName = "Team",
        includeGroups = true,
        conversationIsGroup = true,
        look = Ambient(pattern = Pattern.BREATHE, color = 0xFF123456.toInt(), brightness = 0.4f, speedMs = 1_200),
        ignoreSilent = true,
        repeatWhilePending = true,
        repeatIntervalMs = 20_000,
        repeatPulseMs = 2_000,
        useAppColor = true,
        stableId = "3f0c1d2e",
        excludedPackages = setOf("com.example.a", "com.example.b"),
    )

    @Test
    fun `an unsaved draft comes back with every field the editor can change`() {
        assertEquals(draft, decodeRule(encodeRule(draft)))
    }

    @Test
    fun `the open editor comes back with its rule and whether it is new`() {
        val fresh = RuleEditorState(draft.copy(stableId = null, conversationKey = null), isNew = true)
        assertEquals(fresh, decodeRuleEditor(encodeRuleEditor(fresh)))
        val existing = RuleEditorState(draft, isNew = false)
        assertEquals(existing, decodeRuleEditor(encodeRuleEditor(existing)))
    }
}
