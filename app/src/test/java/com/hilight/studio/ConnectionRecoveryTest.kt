package com.hilight.studio

import android.content.pm.PackageManager
import com.hilight.core.RendererContract
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Play crash (1.0.18-rc.1), root re-detection and the diagnostics added for tester feedback. */
class ConnectionRecoveryTest {

    @Test
    fun `a Shizuku manager that rejects this app is unavailable instead of crashing`() {
        assertEquals(ShizukuPermission.GRANTED, shizukuPermission { PackageManager.PERMISSION_GRANTED })
        assertEquals(ShizukuPermission.DENIED, shizukuPermission { PackageManager.PERMISSION_DENIED })
        // The crash: IShizukuService$Stub$Proxy.checkSelfPermission rethrew the manager's
        // IllegalStateException ("Not an attached client") on the main thread.
        assertEquals(
            ShizukuPermission.UNAVAILABLE,
            shizukuPermission { throw IllegalStateException("Not an attached client") },
        )
        assertEquals(ShizukuPermission.UNAVAILABLE, shizukuPermission { throw SecurityException() })
    }

    @Test
    fun `Shizuku errors reach diagnostics only as fixed codes`() {
        assertEquals("none", shizukuErrorCode(null))
        assertEquals("not_attached", shizukuErrorCode(R.string.shizuku_error_not_attached))
        assertEquals("too_old", shizukuErrorCode(R.string.shizuku_error_too_old))
        assertEquals("other", shizukuErrorCode(R.string.live_status_on))
    }

    @Test
    fun `root is looked for again while unavailable, at most every few seconds`() {
        val due = ROOT_PRESENCE_RECHECK_MS
        assertTrue(shouldRecheckRootPresence(RootBackend.State.UNAVAILABLE, false, due))
        assertFalse(shouldRecheckRootPresence(RootBackend.State.UNAVAILABLE, false, due - 1))
        // A presence-check error may clear; a failed start must stay visible with Retry root.
        assertTrue(shouldRecheckRootPresence(RootBackend.State.ERROR, true, due))
        assertFalse(shouldRecheckRootPresence(RootBackend.State.ERROR, false, due))
        listOf(
            RootBackend.State.AVAILABLE, RootBackend.State.RUNNING, RootBackend.State.STARTING,
            RootBackend.State.REQUESTING, RootBackend.State.DENIED, RootBackend.State.CHECKING,
        ).forEach { assertFalse(it.name, shouldRecheckRootPresence(it, false, Long.MAX_VALUE / 2)) }
    }

    @Test
    fun `unchanged root checks slow down and stop re-pushing`() {
        // Finding 7: with no root, every check re-sent the whole state, three pushes in 13 s idle.
        assertEquals(5_000L, rootPresenceRecheckIntervalMs(0))
        assertEquals(10_000L, rootPresenceRecheckIntervalMs(1))
        assertEquals(40_000L, rootPresenceRecheckIntervalMs(3))
        assertEquals(ROOT_PRESENCE_RECHECK_MAX_MS, rootPresenceRecheckIntervalMs(4))
        assertEquals(ROOT_PRESENCE_RECHECK_MAX_MS, rootPresenceRecheckIntervalMs(50))
        assertFalse(shouldRecheckRootPresence(RootBackend.State.UNAVAILABLE, false, 9_999, 1))
        assertTrue(shouldRecheckRootPresence(RootBackend.State.UNAVAILABLE, false, 10_000, 1))

        val unavailable = RootBackend.State.UNAVAILABLE
        assertFalse(rootPresenceCheckNotifies(unavailable, unavailable, explicit = false))
        // A later grant is still discovered and reported, and the user's Retry always reports.
        assertTrue(rootPresenceCheckNotifies(unavailable, RootBackend.State.AVAILABLE, explicit = false))
        assertTrue(rootPresenceCheckNotifies(unavailable, unavailable, explicit = true))
        assertTrue(rootPresenceCheckNotifies(RootBackend.State.CHECKING, unavailable, explicit = false))
    }

    @Test
    fun `diagnostics include Shizuku and the guards holding the array dark`() {
        val payload = JSONObject(RendererDiagnostics.format(
            status = HelperStatus(alive = false),
            selectedTransport = Transport.AUTO,
            activeTransport = Transport.SHIZUKU,
            appVersionName = "1.0.19", appVersionCode = 21,
            deviceModel = "Pixel", buildId = "test", sdkInt = 37,
            capturedAtEpochMs = 100, capturedAtElapsedRealtimeMs = 100,
            shizuku = ShizukuConnectionDiagnostics(
                state = ShizukuBackend.State.FAILED, installed = true, managerAlive = true,
                serverVersion = 13, permission = "unavailable", fenced = false,
                error = "not_attached",
            ),
            gates = GateDiagnostics(
                notificationAccess = false, ambientSuppression = "quiet_hours",
                alertSuppression = "free text from somewhere", quietHoursEnabled = true,
                inQuietWindow = true, dndSuppressesSignals = false, faceDownOnly = false,
                faceDown = false, screenOffOnly = true, screenOn = true,
            ),
        ))
        val shizuku = payload.getJSONObject("shizuku")
        assertEquals("failed", shizuku.getString("state"))
        assertEquals("unavailable", shizuku.getString("permission"))
        assertEquals("not_attached", shizuku.getString("error"))
        assertEquals(13, shizuku.getInt("serverVersion"))
        val gates = payload.getJSONObject("gates")
        assertFalse(gates.getBoolean("notificationAccess"))
        assertEquals("quiet_hours", gates.getString("ambientSuppression"))
        // Anything outside the fixed vocabulary is replaced, never copied.
        assertEquals("unknown", gates.getString("alertSuppression"))
    }

    @Test
    fun `a renderer that doesn't answer its status can't block the caller`() {
        val executor = Executors.newCachedThreadPool()
        try {
            val call = BoundedCall<String>(executor, timeoutMs = 50)
            assertEquals("ok", call.run { "ok" }?.getOrNull())
            val failure = call.run { throw IllegalStateException("dead") }
            assertTrue(failure!!.isFailure)

            val release = CountDownLatch(1)
            val started = System.nanoTime()
            assertNull("a stuck read times out", call.run { release.await(); "late" })
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 1_000)
            // While the stuck read still runs, later polls return at once instead of queueing.
            val again = System.nanoTime()
            assertNull(call.run { "queued" })
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - again) < 40)

            // A rebound service (a different key) is never held up by the old stuck read.
            assertEquals("rebound", call.run(key = "new binder") { "rebound" }?.getOrNull())

            release.countDown()
            Thread.sleep(50)
            assertEquals("fresh", call.run { "fresh" }?.getOrNull())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `a status read that overlaps the background prefetch shares its answer`() {
        // Finding 1: the main-thread read arriving while the prefetch ran got null at once, which
        // Store treated as an unresolved renderer and turned the LEDs off.
        val executor = Executors.newCachedThreadPool()
        try {
            val call = BoundedCall<String>(executor, timeoutMs = 2_000)
            val entered = CountDownLatch(1)
            val finish = CountDownLatch(1)
            val read: () -> String = {
                entered.countDown()
                finish.await(2, TimeUnit.SECONDS)
                "ok"
            }
            val prefetch = executor.submit<Result<String>?> { call.run("binder", read) }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            val reads = java.util.concurrent.atomic.AtomicInteger()
            val foreground = executor.submit<Result<String>?> {
                call.run("binder") { reads.incrementAndGet(); "second read" }
            }
            Thread.sleep(50)
            finish.countDown()

            assertEquals("ok", foreground.get(2, TimeUnit.SECONDS)?.getOrNull())
            assertEquals("ok", prefetch.get(2, TimeUnit.SECONDS)?.getOrNull())
            assertEquals("the binder was asked once", 0, reads.get())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `a shared read still ends at the first caller's deadline`() {
        val executor = Executors.newCachedThreadPool()
        try {
            val call = BoundedCall<String>(executor, timeoutMs = 150)
            val release = CountDownLatch(1)
            val entered = CountDownLatch(1)
            val first = executor.submit<Result<String>?> {
                call.run("binder") { entered.countDown(); release.await(); "late" }
            }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            Thread.sleep(100)
            val started = System.nanoTime()
            assertNull(call.run("binder") { "unused" })
            val waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            assertTrue("joined caller waited ${waited} ms", waited < 140)
            assertNull(first.get(2, TimeUnit.SECONDS))
            assertTrue(call.isStuck("binder"))
            assertFalse(call.isStuck("other binder"))
            release.countDown()
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `launch starts one background read and never a second while it runs`() {
        val executor = Executors.newCachedThreadPool()
        try {
            val call = BoundedCall<String>(executor, timeoutMs = 1_000)
            val release = CountDownLatch(1)
            val started = java.util.concurrent.atomic.AtomicInteger()
            repeat(5) {
                call.launch("binder") { started.incrementAndGet(); release.await(); "x" }
            }
            Thread.sleep(50)
            assertEquals(1, started.get())
            release.countDown()
            Thread.sleep(50)
            assertFalse(call.isStuck("binder"))
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `held Shizuku output is replayed only to the same confirmed renderer`() {
        val ready = HelperStatus(
            alive = true,
            identityResolved = true,
            ledCount = 8,
            owner = "shizuku",
            rendererContractVersion = RendererContract.CONTRACT_VERSION,
            rendererImplementationRevision = RendererContract.IMPLEMENTATION_REVISION,
            rendererStatusSchemaVersion = RendererContract.STATUS_SCHEMA_VERSION,
            rendererClearAlgorithmVersion = RendererContract.CLEAR_ALGORITHM_VERSION,
            rendererReady = true,
        )
        fun replay(
            current: Long? = 7,
            active: Transport = Transport.SHIZUKU,
            status: HelperStatus = ready,
            busy: Boolean = false,
            driving: Transport? = null,
        ) = shouldReplayDeferredShizukuOutput(7, current, active, status, busy, driving)

        assertTrue(replay())
        assertFalse("a replaced binder", replay(current = 8))
        assertFalse("no binder", replay(current = null))
        assertFalse("another transport", replay(active = Transport.ADB))
        assertFalse("still unresolved", replay(status = ready.copy(identityResolved = false)))
        assertFalse("not ready", replay(status = ready.copy(rendererReady = false)))
        assertFalse("handoff or fence", replay(busy = true))
        assertFalse("already driving", replay(driving = Transport.SHIZUKU))
    }

    @Test
    fun `a held deliberate start survives coalescing but not a disable`() {
        assertTrue(coalescedArm(previousArm = true, replacementEnabled = true, replacementArm = false))
        assertTrue(coalescedArm(previousArm = null, replacementEnabled = true, replacementArm = true))
        assertFalse(coalescedArm(previousArm = true, replacementEnabled = false, replacementArm = false))
        assertFalse(coalescedArm(previousArm = false, replacementEnabled = true, replacementArm = false))
        assertFalse(coalescedArm(previousArm = null, replacementEnabled = true, replacementArm = false))
    }
}
