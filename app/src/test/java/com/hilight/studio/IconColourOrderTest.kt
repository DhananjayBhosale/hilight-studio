package com.hilight.studio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Looking up an icon colour takes time; the newest alert still wins. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class IconColourOrderTest {
    private val mail = AppRule("com.example.mail", "Mail", durationMs = 30_000, stableId = "mail")
    private val chat = AppRule("com.example.chat", "Chat", durationMs = 30_000, stableId = "chat")

    @Test fun `an older alert that waited for its icon colour does not replace a newer one`() {
        val rig = ListenerRig(mail.copy(useAppColor = true), chat)
        val mutex = AppColor::class.java.getDeclaredField("mutex").apply { isAccessible = true }.get(AppColor) as Mutex
        runBlocking { mutex.lock() }
        try {
            rig.post(1, mail.pkg, "first", 1_000)
            assertNull(rig.flashing)
            rig.post(2, chat.pkg, "second", 2_000)
            assertEquals("chat", rig.flashing)
        } finally {
            mutex.unlock()
        }
        awaitLookups(rig)
        assertEquals("chat", rig.flashing)
    }

    @Test fun `an alert that waited for its icon colour still lights when nothing newer came`() {
        val rig = ListenerRig(mail.copy(useAppColor = true))
        rig.post(1, mail.pkg, "first", 1_000)
        awaitLookups(rig)
        assertEquals("mail", rig.flashing)
    }

    private fun awaitLookups(rig: ListenerRig) {
        val scope = NotificationTrigger::class.java.getDeclaredField("observationScope")
            .apply { isAccessible = true }.get(rig.service) as CoroutineScope
        val giveUp = System.nanoTime() + 5_000_000_000
        // The three collectors stay; a fourth child is a lookup still running.
        while (scope.coroutineContext.job.children.count() > 3) {
            check(System.nanoTime() < giveUp) { "the icon lookup never finished" }
            rig.idle()
            Thread.sleep(5)
        }
        rig.idle()
    }
}
