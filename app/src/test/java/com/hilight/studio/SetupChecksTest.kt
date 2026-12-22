package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** The decisions behind the Setup tab that need no phone. */
class SetupChecksTest {
    private val own = "com.hilight.studio"
    private val ownRule = AppRule(own, "HiLight Studio")
    private val anyRule = AppRule(AppRule.ANY_APP, "Any app")

    private fun answers(vararg rules: AppRule, silent: Boolean = false) =
        resolveNotificationRule(rules.toList(), selfTestMessage(own, "HiLight self test", "the LEDs just fired", silent))

    @Test fun `test notification is answered by its own rule or by any app`() {
        assertEquals(ownRule, answers(ownRule))
        assertEquals(anyRule, answers(anyRule))
        assertNotNull(answers(ownRule.copy(keyword = "leds")))
    }

    @Test fun `test notification finds no rule that can answer`() {
        assertNull(answers())
        assertNull(answers(AppRule("chat.app", "Chat")))
        assertNull(answers(ownRule.copy(enabled = false)))
        assertNull(answers(ownRule.copy(trigger = Trigger.FOREGROUND)))
        assertNull(answers(ownRule.copy(keyword = "invoice")))
        assertNull(answers(anyRule.copy(excludedPackages = setOf(own))))
        assertNull(answers(ownRule.copy(conversationKey = "alice", conversationName = "Alice")))
        assertNull(answers(ownRule.copy(ignoreSilent = true), silent = true))
    }

    @Test fun `quiet hours follow the clock of the phone`() {
        fun shown(minutes: Int, is24Hour: Boolean) = clock(minutes, is24Hour, Locale.US, "h:mm a")
        assertEquals("23:00", shown(23 * 60, true))
        assertEquals("07:05", shown(7 * 60 + 5, true))
        assertEquals("11:00 PM", shown(23 * 60, false))
        assertEquals("7:05 AM", shown(7 * 60 + 5, false))
        assertEquals("12:00 AM", shown(0, false))
        // The pattern Android gives for Japanese, where midnight and noon are 0 o'clock.
        assertEquals("午後11:00", clock(23 * 60, false, Locale.JAPAN, "aK:mm"))
    }

    @Test fun `only a call or do not disturb signal needs notification access`() {
        val off = DeviceSignalSettings()
        assertFalse(off.needsNotificationAccess(hasAccess = false))
        assertFalse(off.copy(chargingEnabled = true).needsNotificationAccess(hasAccess = false))
        listOf(off.copy(dndEnabled = true), off.copy(callsEnabled = true)).forEach {
            assertTrue(it.needsNotificationAccess(hasAccess = false))
            assertFalse(it.needsNotificationAccess(hasAccess = true))
        }
    }

    @Test fun `nothing that posts a notification is on by default`() {
        assertTrue(postingFeatures(emptyList(), faceDownOnly = false, shizukuNotice = false).isEmpty())
        // An ordinary notification rule needs no background watcher.
        assertTrue(postingFeatures(listOf(ownRule), faceDownOnly = false, shizukuNotice = false).isEmpty())
    }

    @Test fun `each feature that posts a notification is known`() {
        val watcher = setOf(PostingFeature.BACKGROUND_WATCHER)
        fun of(vararg rules: AppRule, faceDown: Boolean = false, notice: Boolean = false) =
            postingFeatures(rules.toList(), faceDown, notice)
        assertEquals(setOf(PostingFeature.SHIZUKU_NOTICE), of(notice = true))
        assertEquals(watcher, of(faceDown = true))
        assertEquals(watcher, of(ownRule.copy(trigger = Trigger.FOREGROUND)))
        assertEquals(watcher, of(ownRule.copy(onlyWhenFaceDown = true)))
        assertTrue(of(ownRule.copy(onlyWhenFaceDown = true, enabled = false)).isEmpty())
    }
}
