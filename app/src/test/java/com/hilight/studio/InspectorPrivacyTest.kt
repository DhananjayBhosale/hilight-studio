package com.hilight.studio

import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The inspector keeps only what it shows, and nothing once notification access is gone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class InspectorPrivacyTest {
    private val mail = AppRule("com.example.mail", "Mail", durationMs = 30_000, stableId = "mail")
    private val code = mail.copy(keyword = "code", stableId = "code")

    @Test fun `the inspector keeps no message text`() {
        val rig = ListenerRig(code)
        rig.post(1, mail.pkg, "code 1234", 1_000)
        assertEquals("the rule still reads it", "code", rig.flashing)
        assertEquals(listOf<String?>(null), rig.store.recentPeeks.value.map { it.info.text })
    }

    @Test fun `its list survives a reconnect but not a withdrawn permission`() {
        val rig = ListenerRig(mail)
        fun access(value: String) =
            Settings.Secure.putString(rig.context.contentResolver, LISTENERS_SETTING, value)
        access("${rig.context.packageName}/.NotificationTrigger")
        rig.post(1, mail.pkg, "hello", 1_000)
        rig.rebind()
        assertEquals(1, rig.store.recentPeeks.value.size)
        access("")
        rig.rebind()
        assertTrue(rig.store.recentPeeks.value.isEmpty())
    }
}
