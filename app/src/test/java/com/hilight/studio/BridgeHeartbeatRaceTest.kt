package com.hilight.studio

import com.hilight.core.RendererContract
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Review 2 #2: a live helper must never be taken for a previous boot by a read/write race. */
class BridgeHeartbeatRaceTest {

    private fun heartbeat(beat: Long, ts: Long = 100_000L + beat): String = JSONObject()
        .put("ts", ts).put("pid", 4321).put("uid", 2000).put("owner", "adb")
        .put("rendererInstanceId", "adb-instance-1").put("ledCount", 8).put("session", false)
        .put("blackClearPending", false).put("blackClearTerminal", true)
        .put("blackClearUnreleasedFatal", false).put("blackClearResult", "succeeded")
        .put("blackClearAttemptResult", "succeeded").put("blackClearStage", "closed")
        .put("blackClearTimestampElapsedMs", 1L).put("blackClearCycleId", 1L)
        .put("blackClearCycleSource", "automatic").put("blackClearAttemptsUsed", 1)
        .put("blackClearAttemptsRemaining", 0).put("blackClearStopAttemptAvailable", false)
        .put("blackClearCloseFailures", 0).put("lightMinUpdatePeriodMs", 33L)
        .put("blackClearStrategy", "alpha-black").put("blackClearStrategyVersion", 3)
        .put("receivedStateRevision", 1L).put("settledStateRevision", 1L)
        .put("releasedStateRevision", 1L).put("lastSeenManualBlackClearRequestId", 0L)
        .put("lastAcceptedManualBlackClearRequestId", 0L).put("privacyObserverEnabled", false)
        .put("privacyObserverState", "stopped").put("privacyPhase", "inactive")
        .put("rendererContractVersion", RendererContract.CONTRACT_VERSION)
        .put("rendererImplementationRevision", RendererContract.IMPLEMENTATION_REVISION)
        .put("rendererStatusSchemaVersion", RendererContract.STATUS_SCHEMA_VERSION)
        .put("rendererClearAlgorithmVersion", RendererContract.CLEAR_ALGORITHM_VERSION)
        .put("heartbeatElapsedRealtimeMs", beat)
        .toString()

    @Test
    fun `a heartbeat a moment ahead proves nothing but does not exclude the helper for good`() {
        // Review 2: 1 ms ahead marked the live helper dead for the rest of the process. Review 3:
        // a future sample must not count as live either; the next read decides.
        val cache = Bridge.BridgeStatusCache()
        val raced = cache.read(heartbeat(10_001), 110_000, 10_000)
        assertFalse(raced.alive)
        assertFalse(raced.fromPreviousBoot)
        val later = cache.read(heartbeat(10_998), 111_000, 11_000)
        assertTrue(later.alive)
        assertFalse(later.fromPreviousBoot)
    }

    @Test
    fun `a slightly future heartbeat written before this boot is an earlier boot`() {
        // Review 3 #5: 500 ms ahead with a wall time long before this boot passed as live.
        val cache = Bridge.BridgeStatusCache()
        // This boot began at wall 1_000_000 (now 1_010_000 at uptime 10_000); written at 900_000.
        val old = cache.read(heartbeat(10_500, ts = 900_000), 1_010_000, 10_000)
        assertFalse(old.alive)
        assertTrue(old.fromPreviousBoot)
        assertFalse(cache.read(heartbeat(10_500, ts = 900_000), 1_011_000, 11_000).alive)
    }

    @Test
    fun `a real previous boot is still recognised`() {
        val cache = Bridge.BridgeStatusCache()
        val old = cache.read(heartbeat(50_000), 110_000, 1_000)
        assertFalse(old.alive)
        assertTrue(old.fromPreviousBoot)
        assertFalse(cache.read(heartbeat(50_000), 160_000, 50_100).alive)
    }

    @Test
    fun `an older sample read on another thread never replaces a newer one`() {
        val cache = Bridge.BridgeStatusCache()
        cache.read(heartbeat(20_000), 120_000, 20_000)
        // A slower reader publishes a sample it read earlier.
        val stale = cache.read(heartbeat(16_000), 120_000, 20_000)
        assertTrue("the newer heartbeat still decides liveness", stale.alive)
        assertEquals(0L, stale.ageMs)
    }

    @Test
    fun `clocks are sampled when the cache is read, after the file`() {
        val cache = Bridge.BridgeStatusCache()
        var sampled = false
        val status = cache.readAt(
            heartbeat(30_000),
            wallMs = { 130_000L },
            elapsedMs = { sampled = true; 30_000L },
        )
        assertTrue(sampled)
        assertTrue(status.alive)
    }
}
