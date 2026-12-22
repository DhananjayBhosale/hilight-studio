package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Which notifications the listener takes for ones it has already acted on. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class SeenNotificationsTest {
    private val mail = AppRule("com.example.mail", "Mail", durationMs = 30_000, stableId = "mail")
    private val code = mail.copy(keyword = "code", stableId = "code")

    @Test fun `an alert-once notification stays quiet after two hundred others`() {
        val rig = ListenerRig(code)
        rig.post(1, mail.pkg, "code 1", 1_000, alertOnce = true)
        assertEquals("code", rig.flashing)
        rig.store.cancelAlert()
        repeat(220) { rig.post(100 + it, "com.example.other", "n$it", 2_000L + it) }
        rig.post(1, mail.pkg, "code 1", 9_000, alertOnce = true)
        assertNull(rig.flashing)
    }

    @Test fun `the memory of dismissed notifications stays bounded`() {
        val rig = ListenerRig(code)
        repeat(450) {
            rig.post(100 + it, "com.example.other", "n$it", 2_000L + it)
            rig.drop(100 + it)
        }
        val handled = NotificationTrigger::class.java.getDeclaredField("handled")
            .apply { isAccessible = true }.get(rig.service) as Map<*, *>
        assertTrue("${handled.size}", handled.size <= 201)
    }
}
