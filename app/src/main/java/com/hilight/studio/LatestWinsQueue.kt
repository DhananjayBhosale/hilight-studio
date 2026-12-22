package com.hilight.studio

import android.util.Log
import org.json.JSONObject
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Delivers renderer state documents off the main thread, one lane per destination, keeping only
 * the newest waiting document in each lane.
 *
 * Renderer pushes used to run on the main thread: a Shizuku `setState` is a synchronous binder call
 * that waits on the renderer's engine lock, which a frame holds across LED writes and forced-black
 * sleeps, and a bridge push is a file write. Each push is a complete state document, so when two
 * wait for the same destination only the newer one matters.
 *
 * Each destination (one Shizuku binder, the bridge state file) has its own lane: documents for one
 * destination are delivered in order and never two at once, while a stuck binder cannot hold up the
 * file bridge or a newly bound renderer (finding 3). Ordering between destinations during a
 * renderer handoff is not this queue's job: Store sends the source its release document and waits
 * for the renderer's own release proof before anything is sent to the destination.
 */
internal class LatestWinsQueue(private val executor: Executor) {

    constructor(name: String) : this(
        Executors.newCachedThreadPool { r -> Thread(r, name).apply { isDaemon = true } },
    )

    private class Waiting(val json: String, val deliver: (String) -> Unit)

    private class Lane {
        var waiting: Waiting? = null
        var running = false
    }

    private val lanes = HashMap<Any, Lane>()

    /**
     * Queues [json] for [key]. If an older document for [key] is still waiting it is replaced, but a
     * deliberate start it carried survives into the replacement ([carryDeliberateStart]).
     */
    fun submit(key: Any, json: String, deliver: (String) -> Unit) {
        synchronized(lanes) {
            val lane = lanes.getOrPut(key) { Lane() }
            val replaced = lane.waiting
            val next = if (replaced == null) json else carryDeliberateStart(replaced.json, json)
            lane.waiting = Waiting(next, deliver)
            if (lane.running) return
            lane.running = true
        }
        executor.execute { drain(key) }
    }

    private fun drain(key: Any) {
        while (true) {
            val job = synchronized(lanes) {
                val lane = lanes[key] ?: return
                val waiting = lane.waiting
                if (waiting == null) {
                    lane.running = false
                    lanes.remove(key)
                    return
                }
                lane.waiting = null
                waiting
            }
            try {
                job.deliver(job.json)
            } catch (t: Throwable) {
                runCatching { Log.w("HiLight", "background push failed", t) }
            }
        }
    }

    companion object {
        /** Every renderer push, file bridge and Shizuku alike. */
        val pushes by lazy { LatestWinsQueue("hilight-push") }

        /**
         * [replacement], armed when the waiting document it replaces was armed (finding 4).
         *
         * Only a deliberate user action sets "arm", and only an armed document starts the ambient
         * window. Replacing a waiting armed edit with an automatic unarmed update (a notification,
         * a re-push) used to drop that start, so the look never lit. The arm is carried only into a
         * document that still wants output: a disable in between cancels it, so an old start can't
         * open a window later. It is carried only while undelivered, so it can't extend a window.
         */
        internal fun carryDeliberateStart(waiting: String, replacement: String): String {
            val old = runCatching { JSONObject(waiting) }.getOrNull() ?: return replacement
            // Only a start that asked for output counts: a disabled document never passes one on.
            if (!old.optBoolean("arm", false) || !old.optBoolean("enabled", false)) return replacement
            val next = runCatching { JSONObject(replacement) }.getOrNull() ?: return replacement
            if (next.optBoolean("arm", false) || !next.optBoolean("enabled", false)) {
                return replacement
            }
            // The state file is one destination for every helper process. A start meant for one
            // helper never passes to a document scoped to another (review 3 #6). Current app
            // documents carry their window id instead and never set this legacy flag.
            if (old.optString("bridgeRendererInstanceId", "") !=
                next.optString("bridgeRendererInstanceId", "")
            ) return replacement
            return next.put("arm", true).toString()
        }
    }
}
