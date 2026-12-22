package com.hilight.studio

import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.hilight.studio.Fixtures.set
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Calendar

/** Quiet hours take effect on their minute, and when the clock or time zone is changed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class QuietBoundaryTest {
    @Test fun `the guards are checked on every full minute`() {
        val minute = 28_000_000L * 60_000
        assertEquals(30_000, nextGuardCheckMs(minute))
        assertEquals(30_000, nextGuardCheckMs(minute + 30_000))
        assertEquals(1_000, nextGuardCheckMs(minute + 59_000))
        assertEquals(1, nextGuardCheckMs(minute + 59_999))
    }

    @Test fun `a changed clock or time zone is noticed at once`() {
        for (action in listOf(Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)) {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val store = Fixtures.freshStore()
            val now = Calendar.getInstance()
            val minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
            store.set("_quietStart", (minute + 1430) % 1440)
            store.set("_quietEnd", (minute + 60) % 1440)
            store.set("_quietEnabled", true)
            assertNull(store.suppression.value)
            context.sendBroadcast(Intent(action))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(action, Suppression.QUIET_HOURS, store.suppression.value)
        }
    }
}
