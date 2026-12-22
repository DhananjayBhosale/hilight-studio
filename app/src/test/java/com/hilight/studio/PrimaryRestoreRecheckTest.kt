package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Review 5 #3 (PingStore): one failed restoration ping left the surviving primary A fenced for
 * good, because nothing pinged it again. The backend now hands restoration to
 * [PrimaryRestoreRecheck]; these drive that class with a hand-run main queue and worker.
 */
class PrimaryRestoreRecheckTest {

    private val mainQueue = ArrayDeque<Pair<Long, () -> Unit>>()
    private val worker = ArrayDeque<() -> Unit>()
    private val recheck = PrimaryRestoreRecheck<String>(
        onMain = { delayMs, task -> mainQueue.addLast(delayMs to task) },
        offMain = { task -> worker.addLast(task) },
    )

    private var pings = ArrayDeque<Boolean>()
    private var pingedOnWorker = 0
    private var eligible = true
    private var restored = 0
    private val delays = mutableListOf<Long>()

    private fun begin(key: String = "A", generation: Long = 3) = recheck.begin(
        key = key,
        generation = generation,
        ping = {
            check(onWorker) { "ping must run off main" }
            pingedOnWorker++
            pings.removeFirst()
        },
        eligible = { eligible },
        restore = { restored++ },
    )

    private var onWorker = false

    /** Runs queued work until nothing is left or [limit] steps have run. */
    private fun runAll(limit: Int = 50) {
        repeat(limit) {
            val main = mainQueue.removeFirstOrNull()
            if (main != null) {
                delays += main.first
                main.second()
                return@repeat
            }
            val task = worker.removeFirstOrNull() ?: return
            onWorker = true
            task()
            onWorker = false
        }
    }

    @Test
    fun `a failed ping is retried off main until the same primary answers`() {
        pings = ArrayDeque(listOf(false, false, true))
        begin()
        runAll()
        assertEquals(1, restored)
        assertEquals(3, pingedOnWorker)
        assertFalse(recheck.isPending)
        // Each failure backs off before the next ping.
        assertTrue(delays.containsAll(listOf(250L, 500L)))
    }

    @Test
    fun `a failed ping is never an exit, and the recheck keeps waiting`() {
        pings = ArrayDeque(List(8) { false })
        begin()
        runAll()
        assertEquals(0, restored)
        assertTrue(recheck.isPending)
        assertEquals(5_000L, delays.last { it > 0 })
    }

    @Test
    fun `nothing is restored if the primary stopped being eligible during the ping`() {
        // A new quarantine, a removal, the primary's own death or a new generation.
        pings = ArrayDeque(listOf(true))
        begin()
        val first = mainQueue.removeFirst()
        first.second()                         // eligible: the ping is queued off main
        eligible = false
        runAll()
        assertEquals(0, restored)
        assertFalse(recheck.isPending)
    }

    @Test
    fun `a later begin for the same primary does not start a second recheck`() {
        pings = ArrayDeque(listOf(false, true))
        begin()
        begin()
        runAll()
        assertEquals(1, restored)
        assertEquals(2, pingedOnWorker)
    }

    @Test
    fun `a new generation replaces the old recheck, whose late answer is ignored`() {
        pings = ArrayDeque(listOf(true, true))
        begin(generation = 3)
        mainQueue.removeFirst().second()       // generation 3's ping queued
        begin(generation = 4)
        runAll()
        assertEquals("only generation 4 restores", 1, restored)
    }

    @Test
    fun `cancel drops a pending recheck`() {
        pings = ArrayDeque(listOf(true))
        begin()
        recheck.cancel()
        runAll()
        assertEquals(0, restored)
    }

    @Test
    fun `backoff grows to five seconds and stays there`() {
        assertEquals(listOf(250L, 500L, 1_000L, 2_000L, 5_000L, 5_000L),
            (1..6).map { PrimaryRestoreRecheck.retryDelayMs(it) })
    }
}
