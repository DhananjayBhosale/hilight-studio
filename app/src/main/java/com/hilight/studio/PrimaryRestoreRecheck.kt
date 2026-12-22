package com.hilight.studio

/**
 * Brings back a primary Shizuku renderer that outlived the quarantine of an unexpected second
 * service (review 5 #3).
 *
 * The primary is pinged off the main thread. It is restored only after a successful ping and a
 * fresh check on main that nothing changed meanwhile ([eligible]: no new quarantine, removal or
 * death, the same binder generation). A failed ping is never taken as the primary's exit: the
 * recheck stays pending for that same primary and generation and tries again with backoff, until
 * a ping succeeds or the eligibility check fails (the primary's exact death, a removal or another
 * quarantine; the backend starts a new recheck when that one ends).
 *
 * All state is touched only on main; [onMain] runs a task there after a delay and [offMain] runs a
 * blocking task elsewhere.
 */
internal class PrimaryRestoreRecheck<K : Any>(
    private val onMain: (delayMs: Long, task: () -> Unit) -> Unit,
    private val offMain: (task: () -> Unit) -> Unit,
) {
    private data class Target<K>(val key: K, val generation: Long)

    private var pending: Target<K>? = null
    private var attempts = 0

    val isPending: Boolean get() = pending != null

    /**
     * Starts the recheck for [key] at [generation], unless the same one is already pending.
     * [ping] runs off main; [eligible] and [restore] run on main.
     */
    fun begin(
        key: K,
        generation: Long,
        ping: () -> Boolean,
        eligible: () -> Boolean,
        restore: () -> Unit,
    ) {
        val target = Target(key, generation)
        if (pending == target) return
        pending = target
        attempts = 0
        attempt(target, 0L, ping, eligible, restore)
    }

    /** Drops any pending recheck; a late result for it is ignored. */
    fun cancel() {
        pending = null
    }

    private fun attempt(
        target: Target<K>,
        delayMs: Long,
        ping: () -> Boolean,
        eligible: () -> Boolean,
        restore: () -> Unit,
    ) {
        onMain(delayMs) {
            if (!stillWanted(target, eligible)) return@onMain
            offMain {
                val alive = runCatching(ping).getOrDefault(false)
                onMain(0L) {
                    if (!stillWanted(target, eligible)) return@onMain
                    if (alive) {
                        pending = null
                        restore()
                    } else {
                        attempts++
                        attempt(target, retryDelayMs(attempts), ping, eligible, restore)
                    }
                }
            }
        }
    }

    private fun stillWanted(target: Target<K>, eligible: () -> Boolean): Boolean {
        if (pending != target) return false
        if (eligible()) return true
        pending = null
        return false
    }

    companion object {
        private val RETRY_MS = longArrayOf(250, 500, 1_000, 2_000, 5_000)

        /** Delay before attempt [attempt] + 1; it stays at 5 s once reached. */
        fun retryDelayMs(attempt: Int): Long = RETRY_MS[(attempt - 1).coerceIn(0, RETRY_MS.lastIndex)]
    }
}
