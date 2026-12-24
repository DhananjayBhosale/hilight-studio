package com.hilight.studio

import org.json.JSONObject

/**
 * What the LEDs should show: the single answer every send and lifecycle replay uses (review 3).
 * [ambient] is whether the ambient look and privacy rules may light at all: only the master switch
 * allows them, never a Test preview on its own (review 4 #1).
 */
internal data class OutputIntent(
    val enabled: Boolean,
    val alert: JSONObject?,
    val ambient: Boolean = enabled,
)

/** A transient layer with a deadline (0 = none) is over once its deadline has passed. */
internal fun alertStillShowing(untilElapsed: Long, nowElapsed: Long): Boolean =
    untilElapsed <= 0L || nowElapsed < untilElapsed

/**
 * Master on, or a Test preview still showing (which lights even with master off), with the top
 * layer (alert, else a foreground hold) to draw. The alert counts only until its own deadline, so
 * a replay or an automatic push made after it ended can't show it, or keep a master-off Test's
 * output enabled, while its release callback is still pending (review 4 #1).
 */
internal fun outputIntent(
    master: Boolean,
    alert: JSONObject?,
    alertIsPreview: Boolean,
    foreground: JSONObject?,
    alertUntilElapsed: Long = 0L,
    nowElapsed: Long = 0L,
): OutputIntent {
    val showing = alert?.takeIf { alertStillShowing(alertUntilElapsed, nowElapsed) }
    return OutputIntent(
        enabled = master || (showing != null && alertIsPreview),
        alert = showing ?: foreground,
        ambient = master,
    )
}

/**
 * Records a finite layer's absolute end on the elapsed-realtime clock the renderer shares (review 4
 * #1) and returns it, or 0 for a layer held until released. Store stops counting the layer at that
 * moment, whenever the release callback runs, and the renderer shows a late copy only for the time
 * left, or not at all.
 */
internal fun stampAlertDeadline(alert: JSONObject, nowElapsed: Long, durationMs: Int): Long {
    val until = if (durationMs > 0) nowElapsed + durationMs else 0L
    if (until > 0L) alert.put("until", until) else alert.remove("until")
    return until
}

/** A preview that is playing: when it started, on the elapsed-realtime clock, and how long it plays. */
data class PreviewRun(val startedAt: Long, val durationMs: Long) {
    /** How much of it is left at [now], from 1 to 0. */
    fun left(now: Long): Float =
        if (durationMs <= 0L) 0f else (1f - (now - startedAt).toFloat() / durationMs).coerceIn(0f, 1f)
}

/** Everything one send decides from, sampled when the send starts. */
internal data class OutputInputs(
    val master: Boolean,
    val alert: JSONObject?,
    val alertIsPreview: Boolean,
    val alertSource: AlertSource?,
    /** The alert's absolute end on the elapsed-realtime clock, or 0 for none. */
    val alertUntilElapsed: Long,
    val foreground: JSONObject?,
    val guards: GuardState,
    val priority: Int,
    val ambient: Ambient,
    val ambientTimeoutMs: Int,
    val dim: Float,
    val privacyRules: List<PrivacyRule>,
    val nowElapsed: Long,
    /** The alert is the low-battery warning, which the two battery pauses do not hold back. */
    val alertIsBatteryWarning: Boolean = false,
)

/**
 * What one send may show, decided once at its start, before any lifecycle branch can hold it.
 *
 * Two permissions, kept apart (review 5 #1): [rendererEnabled] lets the top layer light, and a
 * finite Test preview may bypass the face-down and screen-off gates for it. [ambientAllowed]
 * keeps an ambient window open; it needs the master switch and every ordinary guard clear, so a
 * Test shown through a guard can't leave the ambient look running under it or after it.
 */
internal data class OutputPlan(
    val inputs: OutputInputs,
    val intent: OutputIntent,
    /** Why the always-on look is held back now, for the UI; null when it may light. */
    val suppression: Suppression?,
    val ambientAllowed: Boolean,
    val rendererEnabled: Boolean,
    val privacyAllowed: Boolean,
) {
    /** Store's output document for this plan, with the window statement it sends now. */
    fun document(
        window: AmbientWindow,
        stateRevision: Long,
        manualBlackClearRequestId: Long?,
    ): String = Bridge.stateJson(
        rendererEnabled,
        inputs.priority, inputs.ambient, intent.alert, inputs.ambientTimeoutMs,
        arm = false, dim = inputs.dim,
        privacyRules = inputs.privacyRules,
        privacyObserverEnabled = privacyAllowed,
        privacyOutputEnabled = privacyAllowed,
        stateRevision = stateRevision,
        manualBlackClearRequestId = manualBlackClearRequestId,
        // An open window keeps its original deadline; the renderer opens each id once, for the
        // time left (review 3 #3, FAIL-2). A closed one ends the renderer's (review 4 #3).
        ambientWindow = window,
    )
}

internal fun planOutput(inputs: OutputInputs): OutputPlan {
    val intent = outputIntent(
        master = inputs.master,
        alert = inputs.alert,
        alertIsPreview = inputs.alertIsPreview,
        foreground = inputs.foreground,
        alertUntilElapsed = inputs.alertUntilElapsed,
        nowElapsed = inputs.nowElapsed,
    )
    val transientShowing = inputs.alert != null &&
        alertStillShowing(inputs.alertUntilElapsed, inputs.nowElapsed)
    val guards = inputs.guards
    val suppression = guards.suppression()
    // A transient top layer lights through the global screen-off switch. A finite manual preview
    // also bypasses face-down-only so a person can test while looking at the screen; notification
    // alerts, privacy output and every non-orientation guard remain fully gated.
    val blocked = guards.outputSuppression(
        hasTransientAlert = transientShowing,
        activeAlertSource = inputs.alertSource.takeIf { transientShowing },
        batteryWarning = transientShowing && inputs.alertIsBatteryWarning,
    )
    return OutputPlan(
        inputs = inputs,
        intent = intent,
        suppression = suppression,
        ambientAllowed = intent.ambient && suppression == null,
        rendererEnabled = intent.enabled && blocked == null,
        privacyAllowed = intent.ambient && guards.alertSuppression() == null &&
            inputs.privacyRules.any { it.enabled },
    )
}

/** The ambient window the user started: an id and its original elapsed-realtime deadline. */
data class AmbientWindow(val id: Long, val untilElapsed: Long)

/**
 * The window statement Store's own output documents carry (review 4 #3): the open window while
 * it lasts, otherwise a closed one (deadline 0) whose id covers every window started up to now.
 * A renderer ends its own window on a closed statement, so a window Store ended (switched off, a
 * guard, a lapse, a Test with master off) can't light again from a later document that carries no
 * start, even when the document that ended it never reached that renderer.
 */
internal fun ambientWindowStatement(
    open: AmbientWindow?,
    nowElapsed: Long,
    lastIssuedId: Long,
): AmbientWindow = open?.takeIf { it.untilElapsed > nowElapsed }
    ?: AmbientWindow(maxOf(lastIssuedId, nowElapsed), 0L)

/**
 * The window a send leaves in place. A deliberate start opens a new one from now when ambient
 * output is allowed; anything that disallows it (switching off, a guard) ends it at once; it lapses
 * at its deadline. Nothing else can move the deadline, so a delayed, repeated or replayed document
 * can't keep the LEDs on past the limit the user chose.
 */
internal fun nextAmbientWindow(
    current: AmbientWindow?,
    startRequested: Boolean,
    intentEnabled: Boolean,
    nowElapsed: Long,
    timeoutMs: Long,
    newId: () -> Long,
): AmbientWindow? = when {
    !intentEnabled -> null
    startRequested -> AmbientWindow(newId(), nowElapsed + timeoutMs)
    current != null && current.untilElapsed <= nowElapsed -> null
    else -> current
}

/**
 * Store's single ambient window, and the two steps of every send that touch it.
 *
 * [plan] runs first in every send, before discovery, root startup, a handoff or the
 * incompatible-service fence can hold the request. So switching off or a guard ends the window even
 * while one of them owns routing, and the replay they owe can't bring it back (review 5 #4). Only a
 * lifecycle-only hold, with master on and every guard clear, leaves the window open for the replay.
 * [document] builds what is actually sent, with the window statement of that moment.
 */
internal class OutputComposer {
    var openWindow: AmbientWindow? = null
        private set
    private var lastIssuedId = 0L

    /** Decides this send's output from [inputs] and updates the window; [startRequested] is arm. */
    fun plan(inputs: OutputInputs, startRequested: Boolean): OutputPlan {
        val plan = planOutput(inputs)
        val now = inputs.nowElapsed
        openWindow = nextAmbientWindow(
            current = openWindow,
            startRequested = startRequested,
            intentEnabled = plan.ambientAllowed,
            nowElapsed = now,
            timeoutMs = inputs.ambientTimeoutMs.toLong(),
        ) {
            // Above every id issued or stated so far, so a new start always opens.
            lastIssuedId = maxOf(lastIssuedId + 1, now)
            lastIssuedId
        }
        return plan
    }

    /**
     * The document for [plan], sent at [nowElapsed]. It states the window: the open one, or a
     * closed one that also ends the renderer's (review 4 #3), alongside any alert the plan lets
     * through.
     */
    fun document(
        plan: OutputPlan,
        nowElapsed: Long,
        stateRevision: Long,
        manualBlackClearRequestId: Long?,
    ): String {
        val statement = ambientWindowStatement(openWindow, nowElapsed, lastIssuedId)
        lastIssuedId = maxOf(lastIssuedId, statement.id)
        return plan.document(statement, stateRevision, manualBlackClearRequestId)
    }
}
