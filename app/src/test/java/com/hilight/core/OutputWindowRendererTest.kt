package com.hilight.core

import com.hilight.studio.AlertSource
import com.hilight.studio.Ambient
import com.hilight.studio.Bridge
import com.hilight.studio.GuardState
import com.hilight.studio.OutputComposer
import com.hilight.studio.OutputInputs
import com.hilight.studio.Pattern
import com.hilight.studio.stampAlertDeadline
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reviews 4 and 5, end to end: every document comes from [OutputComposer], the object Store.send
 * plans and builds its documents with, and is delivered to the real renderer (Engine and
 * LightsBackend) on a fake elapsed-realtime clock. A send that a lifecycle operation holds
 * (discovery, root startup, a handoff) is Store's [OutputComposer.plan] with no document, which is
 * exactly what Store does before it returns.
 */
class OutputWindowRendererTest {

    private var now = 100_000L

    private class Io : LightsBackend.SessionIo {
        var lit = 0
        var color = 0
        override fun open(priority: Int) = true
        override fun close() = true
        override fun set(ids: IntArray, colors: IntArray): Boolean {
            if (FrameVisibility.isVisible(colors)) {
                lit++
                color = colors[0]
            }
            return true
        }
    }

    /** A renderer whose startup cleanup has finished; build every one before taking t0. */
    private inner class Renderer {
        val io = Io()
        val engine: Engine

        init {
            val lights = LightsBackend(io, intArrayOf(1, 2, 3, 4, 5, 6, 7, 8), 33, { now }, { })
            repeat(LightsBackend.MAX_CLEANUP_BORROWS) {
                lights.forceBlack()
                now += LightsBackend.CLEANUP_RETRY_MS
            }
            engine = Engine(lights) { now }
        }

        /** Delivers [doc] (if any) at [t] and renders one frame; returns the colour shown, or 0. */
        fun frame(t: Long, doc: String? = null): Int {
            now = t
            io.lit = 0
            io.color = 0
            doc?.let(engine::setState)
            engine.tickForTest(0, t)
            return if (io.lit > 0) io.color else 0
        }

        fun ambientRemaining(): Long = JSONObject(engine.status()).getLong("ambientRemainingMs")
    }

    /** Store's output state: its composer, and the top layer it holds. */
    private class StoreOutput {
        val composer = OutputComposer()
        var master = false
        var guards = GuardState()
        var alert: JSONObject? = null
        var alertSource: AlertSource? = null
        var alertUntil = 0L
        private var revision = 0L

        fun inputs(t: Long) = OutputInputs(
            master = master,
            alert = alert,
            alertIsPreview = alertSource == AlertSource.PREVIEW,
            alertSource = alertSource,
            alertUntilElapsed = alertUntil,
            foreground = null,
            guards = guards,
            priority = 0,
            ambient = AMBIENT,
            ambientTimeoutMs = TIMEOUT.toInt(),
            dim = 1f,
            privacyRules = emptyList(),
            nowElapsed = t,
        )

        /** A send that goes out at [t]: Store's plan, then its document. */
        fun send(t: Long, arm: Boolean = false): String =
            composer.document(composer.plan(inputs(t), arm), t, ++revision, null)

        /** A send a lifecycle operation holds at [t]: Store plans, then returns. */
        fun held(t: Long, arm: Boolean = false) {
            composer.plan(inputs(t), arm)
        }

        /** Store.holdAlert for a Test preview at [t]: the layer with its deadline, then send. */
        fun test(t: Long, durationMs: Int = 4_000): String {
            val preview = Bridge.alertJson(55, Pattern.SOLID, RED, durationMs, 2_000, 1f, AlertSource.PREVIEW)
            alertUntil = stampAlertDeadline(preview, t, durationMs)
            alert = preview
            alertSource = AlertSource.PREVIEW
            return send(t, arm = true)
        }

        /** Store.releaseAlert: its callback, 150 ms or more after the end. */
        fun release(t: Long): String {
            alert = null
            alertSource = null
            alertUntil = 0L
            return send(t)
        }
    }

    /** A lifecycle idle (handoff, stand-down, discovery): disabled, with no window statement. */
    private fun lifecycleIdle(): String =
        Bridge.stateJson(false, 0, AMBIENT, null, TIMEOUT.toInt(), arm = false)

    private fun window(doc: String): JSONObject = JSONObject(doc).getJSONObject("ambientWindow")

    // Review 5 #1: a Test shown through a guard

    @Test
    fun `a Test shown through face-down-only leaves no ambient running under it or after it`() {
        // _faceDownOnly: master on, phone face up, so the look is held back; the Test lights
        // anyway, and Engine showed a 30 s green window at +4.05 s, +10 s and on late delivery.
        guardedTestStaysAlone(GuardState(faceDownOnly = true, faceDown = false))
    }

    @Test
    fun `a Test shown with the screen on under screen-off-only leaves no ambient either`() {
        guardedTestStaysAlone(GuardState(screenOffOnly = true, screenOn = true))
    }

    private fun guardedTestStaysAlone(guards: GuardState) {
        val r = Renderer()
        val late = Renderer()
        val t0 = now
        val store = StoreOutput().apply { master = true; this.guards = guards }
        assertEquals("the guard holds the look back", 0, r.frame(t0, store.send(t0, arm = true)))
        val test = store.test(t0 + 1_000)
        assertTrue(JSONObject(test).getBoolean("enabled"))
        assertEquals("a closed window goes with the permitted alert", 0L, window(test).getLong("until"))
        assertNull(store.composer.openWindow)
        assertEquals(RED, r.frame(t0 + 1_000, test))
        assertEquals("dark at the deadline, release still pending", 0, r.frame(t0 + 5_050))
        assertEquals(0, r.frame(t0 + 11_000))
        assertEquals(0L, r.ambientRemaining())
        assertEquals("the release, late, changes nothing", 0, r.frame(t0 + 11_100, store.release(t0 + 11_100)))
        assertEquals("first delivered after its end", 0, late.frame(t0 + 5_200, test))
    }

    @Test
    fun `with every guard clear a Test is a start and the look stays after it`() {
        val r = Renderer()
        val t0 = now
        val store = StoreOutput().apply { master = true }
        assertEquals(RED, r.frame(t0, store.test(t0)))
        assertEquals(GREEN, r.frame(t0 + 4_050))
        assertEquals(TIMEOUT - 4_050, r.ambientRemaining())
    }

    // Review 4 #1: a Test with master off

    @Test
    fun `a master-off Test shows only its own layer and the renderer goes dark on time by itself`() {
        val r = Renderer()
        val t0 = now
        val store = StoreOutput()
        assertEquals(RED, r.frame(t0, store.test(t0)))
        assertEquals("dark at the deadline, release callback still pending", 0, r.frame(t0 + 4_050))
        assertEquals(0, r.frame(t0 + 10_000))
        assertEquals(0L, r.ambientRemaining())
    }

    @Test
    fun `a master-off Test can't bring back a window the renderer still had`() {
        // The switch-off document never reached this renderer; the next thing it sees is the Test.
        val r = Renderer()
        val t0 = now
        val store = StoreOutput().apply { master = true }
        assertEquals(GREEN, r.frame(t0, store.send(t0, arm = true)))
        store.master = false
        store.send(t0 + 500)                         // lost on the way
        assertEquals(RED, r.frame(t0 + 1_000, store.test(t0 + 1_000)))
        assertEquals("ambient doesn't come back under it", 0, r.frame(t0 + 5_100))
        assertEquals(0L, r.ambientRemaining())
    }

    @Test
    fun `a Test delivered late shows only its time left, and one delivered after its end never starts`() {
        val late = Renderer()
        val expired = Renderer()
        val t0 = now
        val doc = StoreOutput().test(t0)
        assertEquals(RED, late.frame(t0 + 3_000, doc))
        assertEquals(0, late.frame(t0 + 4_001))
        assertEquals(0, expired.frame(t0 + 31_000, doc))
        assertEquals("a repeat of the same document doesn't start it either", 0, expired.frame(t0 + 31_100, doc))
    }

    @Test
    fun `a send after the Test's end and before its release sends off`() {
        val store = StoreOutput()
        val t0 = now
        store.test(t0)
        val replay = JSONObject(store.send(t0 + 4_000))
        assertFalse(replay.getBoolean("enabled"))
        assertFalse(replay.has("alert"))
    }

    // Review 4 #3 and review 5 #4: guards end the window, lifecycle holds don't

    @Test
    fun `a window a guard ended stays ended when output comes back without a start`() {
        val r = Renderer()
        val t0 = now
        val store = StoreOutput().apply { master = true }
        assertEquals(GREEN, r.frame(t0, store.send(t0, arm = true)))
        store.guards = GuardState(quietEnabled = true, inQuietWindow = true)
        assertEquals(0, r.frame(t0 + 1_000, store.send(t0 + 1_000)))
        store.guards = GuardState()
        assertEquals(0, r.frame(t0 + 6_000, store.send(t0 + 6_000)))
        assertEquals(0L, r.ambientRemaining())
    }

    @Test
    fun `the cancellation holds even when the document that carried it never arrived`() {
        val r = Renderer()
        val t0 = now
        val store = StoreOutput().apply { master = true }
        assertEquals(GREEN, r.frame(t0, store.send(t0, arm = true)))
        store.guards = GuardState(powerSaveMode = true)
        store.send(t0 + 1_000)                       // lost on the way
        store.guards = GuardState()
        assertEquals(0, r.frame(t0 + 6_000, store.send(t0 + 6_000)))
    }

    @Test
    fun `a guard during a lifecycle hold ends the window before the replay`() {
        // DeferredGuard: switched on during quiet hours while discovery held routing, quiet hours
        // ended before the samples finished, and the unarmed replay lit the original window. Root
        // startup and a handoff hold sends the same way.
        for (hold in listOf("discovery", "root startup", "handoff")) {
            val r = Renderer()
            val t0 = now
            val store = StoreOutput().apply {
                master = true
                guards = GuardState(quietEnabled = true, inQuietWindow = true)
            }
            store.held(t0, arm = true)               // switched on while $hold holds routing
            assertNull(hold, store.composer.openWindow)
            r.frame(t0 + 100, lifecycleIdle())
            store.guards = GuardState()
            store.held(t0 + 200)                     // the guard clears while still held
            assertEquals(hold, 0, r.frame(t0 + 300, store.send(t0 + 300)))
            assertEquals(hold, 0L, r.ambientRemaining())
        }
    }

    @Test
    fun `a guard that comes and goes inside a lifecycle hold still ends the window`() {
        val r = Renderer()
        val t0 = now
        val store = StoreOutput().apply { master = true }
        assertEquals(GREEN, r.frame(t0, store.send(t0, arm = true)))
        r.frame(t0 + 100, lifecycleIdle())
        store.guards = GuardState(faceDownOnly = true, faceDown = false)
        store.held(t0 + 200)
        store.guards = GuardState()
        store.held(t0 + 300)
        assertEquals(0, r.frame(t0 + 400, store.send(t0 + 400)))
    }

    @Test
    fun `a lifecycle-only hold keeps the window, so the replay resumes it for the time left`() {
        for (hold in listOf("discovery", "root startup", "handoff")) {
            val r = Renderer()
            val t0 = now
            val store = StoreOutput().apply { master = true }
            assertEquals(hold, GREEN, r.frame(t0, store.send(t0, arm = true)))
            assertEquals(hold, 0, r.frame(t0 + 2_000, lifecycleIdle()))
            store.held(t0 + 2_500)                   // an automatic push while $hold holds routing
            assertEquals(hold, GREEN, r.frame(t0 + 3_000, store.send(t0 + 3_000)))
            assertEquals(hold, TIMEOUT - 3_000, r.ambientRemaining())
        }
    }

    // Review 4 #4: switching on while root starts

    @Test
    fun `switching on while root starts lights once startup replays, and not after the window ends`() {
        val prompt = Renderer()
        val slow = Renderer()
        val automatic = Renderer()
        val t0 = now
        val switchedOn = StoreOutput().apply { master = true }
        switchedOn.held(t0, arm = true)              // Store.startAmbientWindow, then root startup
        assertEquals(GREEN, prompt.frame(t0 + 1_000, switchedOn.send(t0 + 1_000)))
        assertEquals(TIMEOUT - 1_000, prompt.ambientRemaining())
        val slowStore = StoreOutput().apply { master = true }
        slowStore.held(t0, arm = true)
        assertEquals(0, slow.frame(t0 + 31_000, slowStore.send(t0 + 31_000)))
        // An automatic root start opens nothing.
        assertEquals(0, automatic.frame(t0 + 1_000, StoreOutput().apply { master = true }.send(t0 + 1_000)))
    }

    @Test
    fun `a lifecycle idle leaves the window and a new start after a closed statement always opens`() {
        val r = Renderer()
        val t0 = now
        val store = StoreOutput().apply { master = true }
        assertEquals(0, r.frame(t0, store.send(t0)))         // a closed statement at t0
        assertEquals(GREEN, r.frame(t0, store.send(t0, arm = true)))
        assertEquals(0, r.frame(t0 + 2_000, lifecycleIdle()))
        assertEquals(GREEN, r.frame(t0 + 3_000, store.send(t0 + 3_000)))
    }

    @Test
    fun `a notification alert delivered late shows only its time left`() {
        val r = Renderer()
        val t0 = now
        val store = StoreOutput().apply { master = true }
        val alert = Bridge.alertJson(77, Pattern.SOLID, RED, 2_000, 2_000, 1f, AlertSource.NOTIFICATION)
        store.alertUntil = stampAlertDeadline(alert, t0, 2_000)
        store.alert = alert
        store.alertSource = AlertSource.NOTIFICATION
        val doc = store.send(t0)
        assertEquals(RED, r.frame(t0 + 1_500, doc))
        assertEquals(0, r.frame(t0 + 2_001))
    }

    private companion object {
        const val TIMEOUT = 30_000L
        const val RED = 0xffff0000.toInt()
        const val GREEN = 0xff00ff00.toInt()
        val AMBIENT = Ambient(pattern = Pattern.SOLID, color = GREEN, brightness = 1f)
    }
}
