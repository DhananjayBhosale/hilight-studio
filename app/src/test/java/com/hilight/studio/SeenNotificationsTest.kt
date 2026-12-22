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

    @Test fun `a reconnected listener does not replay a notification still in the shade`() {
        val rig = ListenerRig(mail)
        rig.post(1, mail.pkg, "hello", 1_000)
        assertEquals("mail", rig.flashing)
        rig.store.cancelAlert()
        rig.rebind()
        assertNull(rig.flashing)
        rig.post(1, mail.pkg, "hello", 1_000)
        assertNull("the same post again", rig.flashing)
        rig.post(1, mail.pkg, "news", 2_000)
        assertEquals("a newer one", "mail", rig.flashing)
    }

    @Test fun `a notification that was dismissed while the listener was away counts as new`() {
        val rig = ListenerRig(mail)
        rig.post(1, mail.pkg, "hello", 1_000)
        rig.store.cancelAlert()
        rig.drop(1)
        rig.rebind()
        rig.post(1, mail.pkg, "hello", 1_000)
        assertEquals("mail", rig.flashing)
    }

    @Test fun `a text rule first reached after a reconnect still lights once`() {
        val rig = ListenerRig(code)
        rig.post(1, mail.pkg, "waiting", 1_000, alertOnce = true)
        rig.rebind()
        rig.post(1, mail.pkg, "code 1", 2_000, alertOnce = true)
        assertEquals("code", rig.flashing)
        rig.store.cancelAlert()
        rig.rebind()
        rig.post(1, mail.pkg, "code 2", 3_000, alertOnce = true)
        assertNull(rig.flashing)
    }
}
