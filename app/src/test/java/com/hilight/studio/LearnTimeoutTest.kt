package com.hilight.studio

import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** "Learn the next message" gives up by itself instead of waiting for ever. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class LearnTimeoutTest {
    private fun minutes(n: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(n))

    @Test fun `learning ends after five minutes without a message`() {
        val store = Fixtures.freshStore()
        store.startLearning("com.chat")
        minutes(4)
        assertEquals("com.chat", store.learnTarget.value)
        minutes(2)
        assertNull(store.learnTarget.value)
    }

    @Test fun `an earlier attempt's timer does not end a later one`() {
        val store = Fixtures.freshStore()
        store.startLearning("com.chat")
        minutes(4)
        store.stopLearning()
        store.startLearning("com.chat")
        minutes(3)
        assertEquals("com.chat", store.learnTarget.value)
        minutes(3)
        assertNull(store.learnTarget.value)
    }
}
