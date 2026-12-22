package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A reminder follows the rule its notification matches now. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class ReminderRuleChangeTest {
    private val mail = AppRule("com.example.mail", "Mail", durationMs = 30_000, stableId = "mail")
    private val code = mail.copy(keyword = "code", stableId = "code")
    private val quickReminder = code.copy(durationMs = 1_000, repeatWhilePending = true, repeatIntervalMs = 5_000)
    private val slowReminder = mail.copy(durationMs = 1_000, repeatWhilePending = true, repeatIntervalMs = 60_000)

    @Test fun `an update that moves to another rule takes that rule's own reminder time`() {
        val rig = ListenerRig(quickReminder, slowReminder)
        rig.post(1, mail.pkg, "code 1", 1_000, alertOnce = true)
        assertEquals("code", rig.flashing)
        rig.idle(4_000)
        rig.post(1, mail.pkg, "plain", 2_000, alertOnce = true)
        repeat(20) {
            rig.idle(1_000)
            assertNull("${it + 1} s after the update", rig.flashing)
        }
        var reminded = false
        repeat(50) { rig.idle(1_000); reminded = reminded || rig.flashing == "mail" }
        assertTrue("its own reminder still comes", reminded)
    }

    @Test fun `an update that becomes ongoing gets no reminder`() {
        val rig = ListenerRig(quickReminder)
        rig.post(1, mail.pkg, "code 1", 1_000)
        rig.idle(2_000)
        rig.post(1, mail.pkg, "code 1", 2_000, ongoing = true)
        repeat(20) {
            rig.idle(1_000)
            assertNull(rig.flashing)
        }
    }
}
