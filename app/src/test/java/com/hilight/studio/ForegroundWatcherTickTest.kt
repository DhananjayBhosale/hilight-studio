package com.hilight.studio

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Message
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * A re-sync of the "While open" watcher while a check is in flight must not leave two checks
 * running. The in-flight check re-armed itself after the re-sync had already queued a fresh one,
 * so the watcher then looked at the foreground app twice a second for as long as it ran.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class ForegroundWatcherTickTest {

    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    /** Counts each run of the watcher's check on its own thread. */
    private class CountingHandler(looper: Looper, val tick: () -> Runnable) : Handler(looper) {
        @Volatile var ticks = 0
        override fun dispatchMessage(msg: Message) {
            if (msg.callback === tick()) ticks++
            super.dispatchMessage(msg)
        }
    }

    private fun <T> ForegroundWatcher.field(name: String): T {
        val f = ForegroundWatcher::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(this) as T
    }

    private fun ForegroundWatcher.setField(name: String, value: Any) {
        val f = ForegroundWatcher::class.java.getDeclaredField(name)
        f.isAccessible = true
        f.set(this, value)
    }

    private fun tracking() = Intent(context, ForegroundWatcher::class.java)
        .putExtra("trackForegroundApps", true)
        .putExtra("trackFaceDown", false)

    @Before
    fun setUp() {
        Fixtures.resetSingleton()
        context.getSharedPreferences("hilight", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `a re-sync during a check leaves one check running`() {
        val watcher = Robolectric.buildService(ForegroundWatcher::class.java, tracking()).create().get()
        val thread = watcher.field<android.os.HandlerThread>("thread")
        shadowOf(thread.looper).pause()
        val tick = watcher.field<Runnable>("tick")
        val counting = CountingHandler(thread.looper) { tick }
        watcher.setField("handler", counting)

        watcher.onStartCommand(tracking(), 0, 1)
        shadowOf(thread.looper).idle()                  // the first check ran and re-armed itself
        // A check starts: it is no longer queued, so a re-sync cannot remove it.
        counting.removeCallbacks(tick)
        watcher.onStartCommand(tracking(), 0, 2)        // the re-sync, from the main thread
        tick.run()                                      // the in-flight check finishes and re-arms
        shadowOf(Looper.getMainLooper()).idle()

        counting.ticks = 0
        shadowOf(thread.looper).idleFor(Duration.ofMillis(10_000))
        // One check a second: 10 or 11 runs in 10 s. Two chains give about 20.
        assertTrue("checks in 10 s: ${counting.ticks}", counting.ticks in 10..11)
    }
}
