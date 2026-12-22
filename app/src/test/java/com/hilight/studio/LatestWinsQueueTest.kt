package com.hilight.studio

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LatestWinsQueueTest {

    /** Runs queued jobs only when asked, so the test sees exactly what waited. */
    private class ManualExecutor : java.util.concurrent.Executor {
        val jobs = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) { jobs.addLast(command) }
        fun runAll() { while (jobs.isNotEmpty()) jobs.removeFirst().run() }
    }

    private fun doc(enabled: Boolean, arm: Boolean, tag: String) =
        JSONObject().put("enabled", enabled).put("arm", arm).put("tag", tag).toString()

    @Test
    fun `only the newest waiting job per key runs`() {
        val executor = ManualExecutor()
        val queue = LatestWinsQueue(executor)
        val ran = mutableListOf<String>()

        queue.submit("file", "file-1") { ran += it }
        queue.submit("binder", "binder-1") { ran += it }
        queue.submit("file", "file-2") { ran += it }
        queue.submit("binder", "binder-2") { ran += it }
        executor.runAll()

        assertEquals(listOf("file-2", "binder-2"), ran)
    }

    @Test
    fun `a job submitted while an older one runs still runs afterwards`() {
        val executor = ManualExecutor()
        val queue = LatestWinsQueue(executor)
        val ran = mutableListOf<String>()

        queue.submit("file", "first") {
            ran += it
            queue.submit("file", "second") { second -> ran += second }
        }
        executor.runAll()

        assertEquals(listOf("first", "second"), ran)
    }

    @Test
    fun `a failing job does not stop later ones`() {
        val executor = ManualExecutor()
        val queue = LatestWinsQueue(executor)
        val ran = mutableListOf<String>()

        queue.submit("a", "a") { error("binder died") }
        queue.submit("b", "b") { ran += it }
        executor.runAll()

        assertEquals(listOf("b"), ran)

        // The lane whose job failed still delivers the next document.
        queue.submit("a", "a-2") { ran += it }
        executor.runAll()
        assertEquals(listOf("b", "a-2"), ran)
    }

    @Test
    fun `a stuck binder call does not hold up the file bridge`() {
        // Finding 3: one shared worker let a blocked Shizuku setState delay every file write.
        val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
        try {
            val queue = LatestWinsQueue(pool)
            val binderEntered = CountDownLatch(1)
            val releaseBinder = CountDownLatch(1)
            val fileWritten = CountDownLatch(1)

            queue.submit("binder", "visible") {
                binderEntered.countDown()
                releaseBinder.await(5, TimeUnit.SECONDS)
            }
            assertTrue(binderEntered.await(2, TimeUnit.SECONDS))
            queue.submit("bridge-state-file", "idle") { fileWritten.countDown() }

            assertTrue(
                "file write waited for the stuck binder",
                fileWritten.await(1, TimeUnit.SECONDS),
            )
            releaseBinder.countDown()
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `one destination still gets one document at a time in order`() {
        val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
        try {
            val queue = LatestWinsQueue(pool)
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val done = CountDownLatch(1)
            val seen = java.util.Collections.synchronizedList(mutableListOf<String>())
            var concurrent = false
            val inside = java.util.concurrent.atomic.AtomicInteger()

            queue.submit("binder", "1") {
                if (inside.incrementAndGet() > 1) concurrent = true
                seen += it
                entered.countDown()
                release.await(5, TimeUnit.SECONDS)
                inside.decrementAndGet()
            }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            queue.submit("binder", "2") {
                if (inside.incrementAndGet() > 1) concurrent = true
                seen += it
                inside.decrementAndGet()
            }
            queue.submit("binder", "3") {
                if (inside.incrementAndGet() > 1) concurrent = true
                seen += it
                inside.decrementAndGet()
                done.countDown()
            }
            release.countDown()
            assertTrue(done.await(2, TimeUnit.SECONDS))

            assertEquals(listOf("1", "3"), seen.toList())
            assertFalse(concurrent)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `a waiting deliberate start survives an automatic update`() {
        // Finding 4: the user's armed edit was replaced by an unarmed notification push, so the
        // renderer never started the ambient window.
        val executor = ManualExecutor()
        val queue = LatestWinsQueue(executor)
        val delivered = mutableListOf<JSONObject>()

        queue.submit("binder", doc(enabled = true, arm = true, tag = "user")) {
            delivered += JSONObject(it)
        }
        queue.submit("binder", doc(enabled = true, arm = false, tag = "auto")) {
            delivered += JSONObject(it)
        }
        executor.runAll()

        assertEquals(1, delivered.size)
        assertEquals("auto", delivered[0].getString("tag"))
        assertTrue(delivered[0].getBoolean("arm"))
    }

    @Test
    fun `a disable cancels a waiting start`() {
        val executor = ManualExecutor()
        val queue = LatestWinsQueue(executor)
        val delivered = mutableListOf<JSONObject>()

        queue.submit("binder", doc(enabled = true, arm = true, tag = "user")) {
            delivered += JSONObject(it)
        }
        queue.submit("binder", doc(enabled = false, arm = false, tag = "off")) {
            delivered += JSONObject(it)
        }
        queue.submit("binder", doc(enabled = true, arm = false, tag = "auto")) {
            delivered += JSONObject(it)
        }
        executor.runAll()

        assertEquals(1, delivered.size)
        assertEquals("auto", delivered[0].getString("tag"))
        assertFalse(delivered[0].getBoolean("arm"))
    }

    @Test
    fun `a delivered start is not carried into later documents`() {
        val executor = ManualExecutor()
        val queue = LatestWinsQueue(executor)
        val delivered = mutableListOf<JSONObject>()

        queue.submit("binder", doc(enabled = true, arm = true, tag = "user")) {
            delivered += JSONObject(it)
        }
        executor.runAll()
        queue.submit("binder", doc(enabled = true, arm = false, tag = "auto")) {
            delivered += JSONObject(it)
        }
        executor.runAll()

        assertEquals(listOf(true, false), delivered.map { it.getBoolean("arm") })
    }

    @Test
    fun `a start never moves to another destination`() {
        val executor = ManualExecutor()
        val queue = LatestWinsQueue(executor)
        val delivered = mutableListOf<JSONObject>()

        queue.submit("binder", doc(enabled = true, arm = true, tag = "shizuku")) {
            delivered += JSONObject(it)
        }
        queue.submit("bridge-state-file", doc(enabled = true, arm = false, tag = "file")) {
            delivered += JSONObject(it)
        }
        executor.runAll()

        assertEquals(listOf(true, false), delivered.map { it.getBoolean("arm") })
    }

    @Test
    fun `unparseable documents are replaced as they are`() {
        assertEquals("x", LatestWinsQueue.carryDeliberateStart("not json", "x"))
        assertEquals(
            "y",
            LatestWinsQueue.carryDeliberateStart(doc(enabled = true, arm = true, tag = "a"), "y"),
        )
    }
}
