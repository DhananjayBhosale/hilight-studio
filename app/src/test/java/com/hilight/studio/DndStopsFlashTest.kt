package com.hilight.studio

import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Do Not Disturb stops a flash that is already playing, not only the next one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class DndStopsFlashTest {
    private val mail = AppRule("com.example.mail", "Mail", durationMs = 30_000, stableId = "mail")

    @Test fun `turning on Do Not Disturb stops the flash that is playing`() {
        val rig = ListenerRig(mail)
        rig.post(1, mail.pkg, "hello", 1_000)
        assertEquals("mail", rig.flashing)
        rig.filter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        assertNull(rig.flashing)
    }

    @Test fun `asking for Do Not Disturb pauses while it is on stops the flash that is playing`() {
        val rig = ListenerRig(mail)
        rig.store.setRespectDnd(false)
        rig.filter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        rig.post(1, mail.pkg, "hello", 1_000)
        assertEquals("mail", rig.flashing)
        rig.store.setRespectDnd(true)
        assertNull(rig.flashing)
    }

    @Test fun `Do Not Disturb leaves a Test and its own signal alone`() {
        val rig = ListenerRig(mail)
        rig.store.previewLook(Ambient(pattern = Pattern.BLINK), 10_000, "test")
        rig.filter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        assertEquals("test", rig.store.previewKey.value)
        rig.store.stopPreview()

        rig.filter(NotificationManager.INTERRUPTION_FILTER_ALL)
        rig.store.deviceSignals.updateSettings { it.copy(dndEnabled = true) }
        rig.post(1, mail.pkg, "hello", 1_000)
        rig.store.deviceSignals.setMasterEnabled(true)
        rig.filter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        assertEquals(DeviceSignals.OWNER_DND, rig.alertOwner)
        rig.store.setRespectDnd(true)
        assertEquals(DeviceSignals.OWNER_DND, rig.alertOwner)
    }
}
