package com.hilight.studio

import androidx.annotation.StringRes

/** What the main style is doing now, in one answer for the Live tab and the Quick Settings tile. */
internal enum class MainLight {
    NOT_CONNECTED,
    /** The master switch is off. */
    OFF,
    /** A guard such as quiet hours holds the lights dark. */
    PAUSED,
    /** The duty guard is resting the LEDs. */
    RESTING,
    /** The main style is "Off", so only a rule or a signal lights anything. */
    RULES_ONLY,
    /** The auto-off time has passed; "Light again" starts a new one. */
    AUTO_OFF,
    LIT,
}

internal fun mainLight(
    connected: Boolean,
    enabled: Boolean,
    suppressed: Boolean,
    resting: Boolean,
    pattern: Pattern,
    timedOut: Boolean,
): MainLight = when {
    !connected -> MainLight.NOT_CONNECTED
    !enabled -> MainLight.OFF
    suppressed -> MainLight.PAUSED
    resting -> MainLight.RESTING
    pattern == Pattern.OFF -> MainLight.RULES_ONLY
    timedOut -> MainLight.AUTO_OFF
    else -> MainLight.LIT
}

/**
 * The elapsed-realtime moment the main style's light time ends.
 *
 * The window Store opened ([windowUntil], 0 for none) wins: the renderer's status lags it by up to
 * a poll, so right after "Light again" the status still says the time is over. Without one, as after
 * an app restart, the status read at [readAt] is all there is.
 */
internal fun mainStyleLitUntil(status: HelperStatus, windowUntil: Long, readAt: Long): Long = when {
    windowUntil > 0L -> windowUntil
    status.ambientHeld -> 0L
    else -> readAt + status.ambientRemainingMs.coerceAtLeast(0L)
}

/** The tile's second line. A guard is named even while the switch is off, as it always was. */
@StringRes
internal fun tileSubtitle(light: MainLight, suppression: Suppression?, pattern: Pattern): Int = when {
    light == MainLight.NOT_CONNECTED -> R.string.tile_no_renderer
    suppression != null -> suppression.shortRes
    light == MainLight.OFF -> R.string.tile_off
    light == MainLight.RESTING -> R.string.tile_resting
    light == MainLight.RULES_ONLY -> R.string.live_rules_only
    light == MainLight.AUTO_OFF -> R.string.tile_timed_out
    else -> pattern.labelRes
}

internal enum class TileTap { OPEN_SETUP, LIGHT_AGAIN, TOGGLE }

internal fun tileTap(light: MainLight): TileTap = when (light) {
    MainLight.NOT_CONNECTED -> TileTap.OPEN_SETUP
    MainLight.AUTO_OFF -> TileTap.LIGHT_AGAIN
    else -> TileTap.TOGGLE
}

/** The look a "Try an effect" tile plays; the same one [Store.preview] publishes while it plays. */
internal fun effectLook(pattern: Pattern, color: Int) =
    Ambient(pattern = pattern, color = color, speedMs = EFFECT_SPEED_MS, brightness = 1f)

internal const val EFFECT_SPEED_MS = 1200

/**
 * This main style changed to the tried [effect], with the user's brightness kept. Rainbow and random
 * have no colour of their own, so the user's stays, and they take the options the effect plays with
 * (see [Bridge.alertJson]).
 */
internal fun Ambient.withEffect(effect: Ambient): Ambient {
    val next = copy(pattern = effect.pattern, speedMs = effect.speedMs)
    return when (effect.pattern) {
        Pattern.RAINBOW -> next.copy(rainbowSpread = true)
        Pattern.RANDOM -> next.copy(
            randomIntervalMs = 500, randomPerLed = true, randomSmooth = true, randomSaturation = 1f,
        )
        else -> next.copy(color = effect.color)
    }
}

/** A rule's name in Live's list: "App › Chat" for a chat rule, so two rules for one app differ. */
internal fun liveRuleTitle(app: String, chat: String?, chatTitle: (String, String) -> String): String =
    if (chat.isNullOrBlank()) app else chatTitle(app, chat)
