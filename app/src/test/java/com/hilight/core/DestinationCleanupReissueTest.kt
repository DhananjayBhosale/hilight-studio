package com.hilight.core

import com.hilight.studio.Ambient
import com.hilight.studio.AmbientWindow
import com.hilight.studio.Bridge
import com.hilight.studio.HelperStatus
import com.hilight.studio.Pattern
import com.hilight.studio.PostExitCleanupProgress
import com.hilight.studio.postExitCleanupProgress
import com.hilight.studio.shizukuHelperStatusFromJson
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OBS-11 (device pass, B7): after an app update the attached Shizuku renderer was still lit from
 * the previous app process. Store's destination cleanup request reached it while its session was
 * open, so the real renderer marked it seen but not accepted, and Store waited out its 8 s limit
 * before asking again: "not connected" for 10–23 s. This drives the real Engine through that
 * sequence and Store's [postExitCleanupProgress] decision on the status it reports.
 */
class DestinationCleanupReissueTest {

    private var now = 100_000L

    private class Io : LightsBackend.SessionIo {
        override fun open(priority: Int) = true
        override fun close() = true
        override fun set(ids: IntArray, colors: IntArray) = true
    }

    private val engine: Engine = run {
        val lights = LightsBackend(Io(), intArrayOf(1, 2, 3, 4, 5, 6, 7, 8), 33, { now }, { })
        repeat(LightsBackend.MAX_CLEANUP_BORROWS) {
            lights.forceBlack()
            now += LightsBackend.CLEANUP_RETRY_MS
        }
        Engine(lights) { now }
    }

    private fun tick(ms: Long = 100) {
        now += ms
        engine.tickForTest(0, now)
    }

    /**
     * The status as the Shizuku service answers it: the Engine's own, plus the identity and
     * readiness HiLightUserService.status() adds for a renderer that finished its start-up.
     */
    private fun status(): HelperStatus = shizukuHelperStatusFromJson(
        JSONObject(engine.status())
            .put("rendererContractVersion", RendererContract.CONTRACT_VERSION)
            .put("rendererImplementationRevision", RendererContract.IMPLEMENTATION_REVISION)
            .put("rendererStatusSchemaVersion", RendererContract.STATUS_SCHEMA_VERSION)
            .put("rendererClearAlgorithmVersion", RendererContract.CLEAR_ALGORITHM_VERSION)
            .put("rendererReady", true),
        true,
    )

    private fun cleanup(revision: Long, requestId: Long) = Bridge.stateJson(
        false, 0, AMBIENT, null, 30_000, arm = false, privacyRules = emptyList(),
        privacyObserverEnabled = false, privacyOutputEnabled = false,
        stateRevision = revision, manualBlackClearRequestId = requestId,
    )

    private fun progress(revision: Long, requestId: Long, reissuesLeft: Boolean = true, late: Boolean = false) =
        postExitCleanupProgress(status(), true, revision, requestId, null, late, reissuesLeft)

    @Test
    fun `a cleanup seen while still lit is asked again as soon as the renderer is idle, and then proved`() {
        // Lit by the previous app process's output.
        engine.setState(Bridge.stateJson(true, 0, AMBIENT, null, 30_000, arm = false,
            stateRevision = 10, ambientWindow = AmbientWindow(now, now + 30_000)))
        tick()
        assertTrue("lit before the update", status().sessionOpen)

        engine.setState(cleanup(revision = 11, requestId = 500))
        val seen = status()
        assertEquals(500L, seen.lastSeenManualBlackClearRequestId)
        assertNotEquals("the real renderer refuses it while lit", 500L, seen.lastAcceptedManualBlackClearRequestId)
        assertEquals("still lit: wait", PostExitCleanupProgress.WAIT,
            postExitCleanupProgress(seen, true, 11, 500, null, false, true))

        repeat(100) { if (progress(11, 500) == PostExitCleanupProgress.WAIT) tick() }
        assertEquals("idle now: ask again at once", PostExitCleanupProgress.REISSUE, progress(11, 500))
        // Before, nothing but the deadline could end the wait.
        assertEquals(PostExitCleanupProgress.WAIT, progress(11, 500, reissuesLeft = false))
        assertEquals(PostExitCleanupProgress.TIMED_OUT, progress(11, 500, reissuesLeft = false, late = true))

        engine.setState(cleanup(revision = 12, requestId = 501))
        repeat(100) { if (progress(12, 501) != PostExitCleanupProgress.PROVED) tick() }
        assertEquals("the reissued request is accepted and proved", PostExitCleanupProgress.PROVED, progress(12, 501))
    }

    @Test
    fun `a cleanup the renderer simply hasn't processed yet is not reissued`() {
        val idle = status()
        assertEquals(PostExitCleanupProgress.WAIT,
            postExitCleanupProgress(idle, true, 20, idle.lastSeenManualBlackClearRequestId + 1, null, false, true))
    }

    @Test
    fun `a different destination is never reissued or proved`() {
        engine.setState(cleanup(revision = 30, requestId = 700))
        repeat(50) { tick() }
        assertEquals(PostExitCleanupProgress.WAIT,
            postExitCleanupProgress(status(), false, 30, 700, null, false, true))
    }

    private companion object {
        val AMBIENT = Ambient(pattern = Pattern.SOLID, color = 0xff00ff00.toInt(), brightness = 1f)
    }
}
