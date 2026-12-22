package com.hilight.studio

import com.hilight.core.RendererContract
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Review 2: the order in which Store's send path decides, as the pure rules it is built from. */
class StoreOrderingTest {

    private val current = HelperStatus(
        alive = true,
        identityResolved = true,
        ledCount = 8,
        pid = 4321,
        uid = 2000,
        owner = "adb",
        rendererInstanceId = "adb-1",
        rendererContractVersion = RendererContract.CONTRACT_VERSION,
        rendererImplementationRevision = RendererContract.IMPLEMENTATION_REVISION,
        rendererStatusSchemaVersion = RendererContract.STATUS_SCHEMA_VERSION,
        rendererClearAlgorithmVersion = RendererContract.CLEAR_ALGORITHM_VERSION,
        rendererReady = true,
    )
    private val root = current.copy(owner = "root", uid = 0, rendererInstanceId = "root-1")
    private val shizuku = current.copy(owner = "shizuku", rendererInstanceId = "")

    @Test
    fun `a fatal session is fenced before any readiness check on every transport`() {
        // Review 2 #4: with output requested, readiness checks used to return first and send a
        // plain idle document, skipping the exact-exit recovery.
        val fatal = current.copy(blackClearUnreleasedFatal = true)
        assertEquals(SendGate.FATAL_FENCE, sendGate(Transport.ADB, fatal, wantsOutput = true, shizukuGeneration = null))
        assertEquals(SendGate.FATAL_FENCE, sendGate(Transport.ROOT, root.copy(blackClearUnreleasedFatal = true), true, null))
        assertEquals(SendGate.FATAL_FENCE, sendGate(Transport.SHIZUKU, shizuku.copy(blackClearUnreleasedFatal = true), true, 3))
        assertEquals(SendGate.FATAL_FENCE, sendGate(Transport.ADB, fatal, wantsOutput = false, shizukuGeneration = null))
    }

    @Test
    fun `an unresolved bridge read still comes first`() {
        val torn = current.copy(identityResolved = false, blackClearUnreleasedFatal = true)
        assertEquals(SendGate.BRIDGE_UNRESOLVED, sendGate(Transport.ADB, torn, true, null))
    }

    @Test
    fun `a selected ADB helper that isn't running routes to the unusable branch`() {
        // Store stands the Shizuku renderer down on this branch (issue 13).
        val gone = current.copy(alive = false)
        assertEquals(SendGate.BRIDGE_UNUSABLE, sendGate(Transport.ADB, gone, wantsOutput = true, shizukuGeneration = null))
        // Switching off needs no visible target and goes on to release.
        assertEquals(SendGate.PROCEED, sendGate(Transport.ADB, gone, wantsOutput = false, shizukuGeneration = null))
        assertEquals(SendGate.PROCEED, sendGate(Transport.ADB, current, wantsOutput = true, shizukuGeneration = null))
    }

    @Test
    fun `an unconfirmed Shizuku read is held, not treated as stale`() {
        val late = HelperStatus(alive = true, identityResolved = false, owner = "shizuku")
        assertEquals(SendGate.SHIZUKU_UNCONFIRMED, sendGate(Transport.SHIZUKU, late, true, 3))
        assertEquals(SendGate.SHIZUKU_UNCONFIRMED, sendGate(Transport.SHIZUKU, shizuku, true, null))
        assertEquals(SendGate.PROCEED, sendGate(Transport.SHIZUKU, shizuku, true, 3))
        // With nothing to show, a stale renderer is quarantined as before.
        assertEquals(SendGate.STALE_FENCE, sendGate(Transport.SHIZUKU, late, false, 3))
    }

    @Test
    fun `held output replays only after a complete read made after it was held`() {
        // Review 2 #3: a failed read fell back to the last complete sample and confirmed it.
        fun replay(readSince: Boolean) = shouldReplayDeferredShizukuOutput(
            deferredGeneration = 3,
            currentGeneration = 3,
            active = Transport.SHIZUKU,
            status = shizuku,
            lifecycleBusy = false,
            driving = null,
            completeReadSinceDeferral = readSince,
        )
        assertFalse(replay(readSince = false))
        assertTrue(replay(readSince = true))
    }

    @Test
    fun `the queue never passes a start on from a disabled document`() {
        val disabledArmed = JSONObject().put("enabled", false).put("arm", true).toString()
        val visible = JSONObject().put("enabled", true).put("arm", false).toString()
        assertFalse(JSONObject(LatestWinsQueue.carryDeliberateStart(disabledArmed, visible)).getBoolean("arm"))
    }

    @Test
    fun `an import over the rule limit says so`() {
        // FAIL-3: the cap was reported as an invalid file.
        val existing = (1..2).map { AppRule(pkg = "com.saved$it", label = "Saved $it") }
        val imported = (1..500).map { AppRule(pkg = "com.imported$it", label = "Imported $it") }
        val error = runCatching { RuleBackup.merge(existing, imported) }.exceptionOrNull()
        assertTrue(error is RuleBackup.TooManyRules)
        assertEquals(502, (error as RuleBackup.TooManyRules).total)
        assertTrue("still an IllegalArgumentException for older callers", error is IllegalArgumentException)
        assertEquals(500, RuleBackup.merge(emptyList(), imported).rules.size)
    }

    @Test
    fun `the current intent is master or a Test preview still showing`() {
        // Review 3 #7: an automatic update during a master-off Test rebuilt enabled from master.
        val alert = JSONObject().put("id", 1)
        val foreground = JSONObject().put("id", 2)
        assertTrue(outputIntent(master = false, alert = alert, alertIsPreview = true, foreground = null).enabled)
        assertFalse(outputIntent(master = false, alert = alert, alertIsPreview = false, foreground = null).enabled)
        assertFalse("an ended preview no longer lights", outputIntent(false, null, true, null).enabled)
        assertEquals(foreground, outputIntent(true, null, false, foreground).alert)
        assertEquals(alert, outputIntent(true, alert, false, foreground).alert)
    }

    /** Callbacks run only when the test says so, in the order it chooses. */
    private class Scheduler {
        private val queue = ArrayDeque<() -> Unit>()
        fun post(job: () -> Unit) { queue.addLast(job) }
        fun runAll() { while (queue.isNotEmpty()) queue.removeFirst()() }
    }

    @Test
    fun `a discovery callback can't replay after another lifecycle took over and master went off`() {
        // Review 3 #1, as Store sequences it: discovery starts with output on, Disconnect starts a
        // handoff before the 150 ms sample, the user switches off, then both callbacks run.
        val owner = LifecycleOwner()
        val scheduler = Scheduler()
        var master = true
        val sent = mutableListOf<Boolean>()
        fun replay() { sent += outputIntent(master, null, false, null).enabled }

        val discovery = owner.takeOver(LifecycleOwner.Kind.DISCOVERY)
        scheduler.post { if (owner.isCurrent(discovery)) replay() }
        val handoff = owner.takeOver(LifecycleOwner.Kind.HANDOFF)
        master = false
        scheduler.post { if (owner.isCurrent(handoff)) replay() }
        scheduler.runAll()

        assertEquals("only the handoff replays, and it sends off", listOf(false), sent)
        assertEquals(LifecycleOwner.Kind.HANDOFF, owner.owner)
    }

    @Test
    fun `the incompatible-service fence also takes over from discovery`() {
        val owner = LifecycleOwner()
        val discovery = owner.takeOver(LifecycleOwner.Kind.DISCOVERY)
        owner.takeOver(LifecycleOwner.Kind.INCOMPATIBLE_FENCE)
        assertFalse(owner.isCurrent(discovery))
    }

    @Test
    fun `the ambient window keeps its original deadline across a fake clock`() {
        // Review 3 #3: starts and resumes used to be measured from delivery, not from the start.
        var ids = 0L
        val newId = { ++ids }
        val started = nextAmbientWindow(null, startRequested = true, intentEnabled = true,
            nowElapsed = 1_000, timeoutMs = 30_000, newId = newId)!!
        assertEquals(AmbientWindow(1, 31_000), started)
        // Automatic sends keep the same window and deadline while it lasts.
        assertEquals(started, nextAmbientWindow(started, false, true, 20_000, 30_000, newId))
        assertEquals(started, nextAmbientWindow(started, false, true, 30_999, 30_000, newId))
        // It lapses at its deadline; nothing reopens it but a new start.
        assertNull(nextAmbientWindow(started, false, true, 31_000, 30_000, newId))
        // Switching off ends it at once, before any lifecycle branch can hold the request.
        assertNull(nextAmbientWindow(started, false, false, 2_000, 30_000, newId))
        assertNull("a start while off is no start", nextAmbientWindow(null, true, false, 2_000, 30_000, newId))
        assertEquals(AmbientWindow(2, 62_000), nextAmbientWindow(started, true, true, 32_000, 30_000, newId))
    }

    @Test
    fun `only a visible document carries an open window, a disabled one closes it`() {
        val ambient = Ambient()
        val window = AmbientWindow(7, 40_000)
        val on = JSONObject(Bridge.stateJson(true, 0, ambient, null, arm = false, ambientWindow = window))
        assertEquals(7L, on.getJSONObject("ambientWindow").getLong("id"))
        assertEquals(40_000L, on.getJSONObject("ambientWindow").getLong("until"))
        assertFalse(on.getBoolean("arm"))
        val off = JSONObject(Bridge.stateJson(false, 0, ambient, null, arm = false, ambientWindow = window))
        assertEquals(0L, off.getJSONObject("ambientWindow").getLong("until"))
        // Lifecycle idles pass no statement and leave the renderer's window alone.
        assertFalse(JSONObject(Bridge.stateJson(false, 0, ambient, null, arm = false)).has("ambientWindow"))
    }

    @Test
    fun `output documents state the open window, else a closed one covering every earlier id`() {
        // Review 4 #3: Store dropped its window on a guard, the renderer kept the deadline.
        val open = AmbientWindow(500, 30_500)
        assertEquals(open, ambientWindowStatement(open, nowElapsed = 1_000, lastIssuedId = 500))
        assertEquals(AmbientWindow(30_500, 0), ambientWindowStatement(open, 30_500, 500))
        assertEquals(AmbientWindow(2_000, 0), ambientWindowStatement(null, 2_000, 500))
        // Ids allocated in the same millisecond run ahead of the clock; still covered.
        assertEquals(AmbientWindow(2_003, 0), ambientWindowStatement(null, 2_000, 2_003))
    }

    @Test
    fun `a transient layer counts only until its deadline, and a Test never allows ambient`() {
        // Review 4 #1: Store checked only whether the alert slot was filled until its release
        // callback ran, 150 ms or more after the end.
        val test = JSONObject().put("id", 1)
        assertTrue(outputIntent(false, test, true, null, alertUntilElapsed = 5_000, nowElapsed = 4_999).enabled)
        assertFalse(outputIntent(false, test, true, null, 5_000, 4_999).ambient)
        assertFalse(outputIntent(false, test, true, null, 5_000, 5_000).enabled)
        assertNull(outputIntent(false, test, true, null, 5_000, 5_150).alert)
        // With master on the layer under it comes back as the alert ends.
        val foreground = JSONObject().put("id", 2)
        assertEquals(foreground, outputIntent(true, test, false, foreground, 5_000, 5_000).alert)
        assertTrue(outputIntent(true, test, true, null, 5_000, 1_000).ambient)
        // No deadline: held until replaced or released.
        assertEquals(test, outputIntent(true, test, false, null, 0, Long.MAX_VALUE).alert)
    }

    @Test
    fun `a fence whose primary outlived the unexpected second service is lifted, not waited on`() {
        // Review 4 #2, the store.log sequence: A (generation 3) owns output, unexpected B
        // (generation 4) arrives and Store fences A; B dies and the backend restores A.
        val tracked = mutableSetOf(3L, 4L)
        fun survivor(unresolved: Boolean, connected: Boolean, current: Long?) =
            shizukuFenceSurvivorRestorable(true, unresolved, connected, 3L, current)
        fun unfounded(unresolved: Boolean) = shizukuFenceIsUnfounded(true, unresolved, 3L) { it in tracked }

        assertFalse("B still alive", survivor(unresolved = true, connected = false, current = 3))
        assertFalse(unfounded(unresolved = true))
        tracked -= 4L                        // B's exact death; A restored as connected
        assertTrue("same live A restored", survivor(unresolved = false, connected = true, current = 3))
        assertFalse("A never counts as exited", unfounded(unresolved = false))

        // A died instead and a replacement C validated: that is the exit path, not a restore.
        tracked -= 3L
        tracked += 5L
        assertFalse(survivor(unresolved = false, connected = true, current = 5))
        assertTrue(unfounded(unresolved = false))
        // Between renderers, or with nothing fenced, neither applies.
        assertFalse(survivor(unresolved = false, connected = true, current = null))
        assertFalse(shizukuFenceSurvivorRestorable(false, false, true, 3L, 3L))
        assertFalse(shizukuFenceSurvivorRestorable(true, false, true, null, null))
    }

    @Test
    fun `the fence's safe idle reaches the live primary as well as the rejected renderer`() {
        // Review 4 #2: only the rejected service got it, so a fenced primary kept its last
        // output and missed a switch-off.
        assertEquals(listOf("A"), safeIdleTargets(incompatible = null, primary = "A"))
        assertEquals(listOf("R", "A"), safeIdleTargets(incompatible = "R", primary = "A"))
        assertEquals(listOf("R"), safeIdleTargets(incompatible = "R", primary = null))
        assertEquals(emptyList<String>(), safeIdleTargets<String>(null, null))
    }

    @Test
    fun `two helpers sharing the state file key never pass a start between them`() {
        // Review 3 #6: armed A then unarmed B on the same queue key gave B a fresh 30 s window.
        val executor = object : java.util.concurrent.Executor {
            val jobs = ArrayDeque<Runnable>()
            override fun execute(command: Runnable) { jobs.addLast(command) }
        }
        val queue = LatestWinsQueue(executor)
        val delivered = mutableListOf<JSONObject>()
        queue.submit("bridge-state-file", JSONObject().put("enabled", true).put("arm", true)
            .put("bridgeRendererInstanceId", "adb-A").toString()) { delivered += JSONObject(it) }
        queue.submit("bridge-state-file", JSONObject().put("enabled", true).put("arm", false)
            .put("bridgeRendererInstanceId", "adb-B").toString()) { delivered += JSONObject(it) }
        while (executor.jobs.isNotEmpty()) executor.jobs.removeFirst().run()

        assertEquals(1, delivered.size)
        assertEquals("adb-B", delivered[0].getString("bridgeRendererInstanceId"))
        assertFalse(delivered[0].getBoolean("arm"))
    }

    @Test
    fun `a destination already fatal before cleanup is terminated, not retried forever`() {
        // Review 3 #4: the readiness check rejected it on every retry and stranded the handoff.
        val fatal = current.copy(blackClearUnreleasedFatal = true)
        assertTrue(isConfirmedFatalDestination(Transport.ADB, fatal, null))
        assertTrue(isConfirmedFatalDestination(Transport.ROOT, root.copy(blackClearUnreleasedFatal = true), null))
        assertTrue(isConfirmedFatalDestination(Transport.SHIZUKU, shizuku.copy(blackClearUnreleasedFatal = true), 4))
        assertFalse("no tracked binder", isConfirmedFatalDestination(Transport.SHIZUKU, shizuku.copy(blackClearUnreleasedFatal = true), null))
        assertFalse("unresolved", isConfirmedFatalDestination(Transport.ADB, fatal.copy(identityResolved = false), null))
        assertFalse("not fatal", isConfirmedFatalDestination(Transport.ADB, current, null))
        assertFalse("no exact instance", isConfirmedFatalDestination(Transport.ADB, fatal.copy(rendererInstanceId = ""), null))
    }

    @Test
    fun `an upgrade's fence is released whichever order the exit and the fence arrive in`() {
        // B3 device finding: after adb install -r replaced the r9 renderer, the app stayed
        // "not connected" forever.
        val tracked = mutableSetOf(3L)
        fun unfounded(armed: Boolean, unresolved: Boolean, fenced: Long?) =
            shizukuFenceIsUnfounded(armed, unresolved, fenced) { it in tracked }

        // Order A: the fence armed while the old renderer (generation 3) was still tracked.
        assertFalse("its exit is still to come", unfounded(true, true, 3))
        tracked -= 3L                     // exact death confirmed, backend rebinding
        assertFalse("wait for the replacement to validate", unfounded(true, true, 3))
        assertTrue("replacement validated, the fenced renderer is gone", unfounded(true, false, 3))

        // Order B: the exit was handled first, so the fence armed with no renderer to wait on.
        assertFalse(unfounded(true, true, null))
        assertTrue(unfounded(true, false, null))

        // Never released while the fenced renderer is still tracked, or when nothing is fenced.
        tracked += 4L
        assertFalse(unfounded(true, false, 4))
        assertFalse(unfounded(false, false, null))
    }
}
