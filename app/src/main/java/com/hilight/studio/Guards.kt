package com.hilight.studio

/**
 * Everything the guards need to decide whether the array may light, with no Context attached.
 *
 * Pulled out of [Store] for the same reason the renderer's safety limiter is a class of its own: this
 * is four independent rules in a priority order, the kind of thing that breaks quietly and shows up
 * as "the light just doesn't work sometimes".
 *
 * [batteryPct] is the *effective* level — a charging phone reports 100, because there is no reason to
 * hold the array back on the charger.
 */
data class GuardState(
    val screenOffOnly: Boolean = false,
    val screenOn: Boolean = false,
    val faceDownOnly: Boolean = false,
    val faceDown: Boolean = false,
    val quietEnabled: Boolean = false,
    val quietDim: Boolean = false,
    val inQuietWindow: Boolean = false,
    val saverGuard: Boolean = true,
    val powerSaveMode: Boolean = false,
    val batteryGuard: Boolean = true,
    val batteryPct: Int = 100,
    val batteryMinPct: Int = Limits.BATTERY_DEFAULT_PCT,
) {
    /** Why the array must stay dark right now, or null if it may light. */
    fun suppression(): Suppression? {
        if (screenOffOnly && screenOn) return Suppression.SCREEN_ON
        return alertSuppression()
    }

    /**
     * Why a per-app notification flash must not fire right now, or null if it may.
     *
     * Everything [suppression] covers except the global "only while the screen is off" switch. That
     * switch is about the always-on look: it says when a glow is worth having, not that the phone
     * should stop telling you things. Letting it silence alerts made every per-app colour dead for
     * as long as the screen was on, and left each rule's own screen-off checkbox — the control that
     * actually means "only flash when I can't see the screen" — with nothing to do.
     *
     * Quiet hours and the two battery rules do still hold: being dark at 3am, or on a nearly flat
     * phone, is the entire point of them.
     */
    fun alertSuppression(): Suppression? {
        if (faceDownOnly && !faceDown) return Suppression.NOT_FACE_DOWN
        // a dimmed quiet window is not a suppression: it still lights, just far lower
        if (quietEnabled && !quietDim && inQuietWindow) return Suppression.QUIET_HOURS
        // Battery Saver is a direct request to stop spending power on extras, so it outranks the
        // level threshold and holds even on the charger.
        if (saverGuard && powerSaveMode) return Suppression.POWER_SAVER
        // strictly below, to match the "Pause below N%" label on the slider
        if (batteryGuard && batteryPct < batteryMinPct) return Suppression.LOW_BATTERY
        return null
    }
}

/**
 * Every guard verdict an output decision reads (review 6 #2): the always-on look, notification
 * alerts, a Test preview, and privacy output, which follows the alert rules. [GuardState.suppression]
 * alone can't show a change: under screen-off-only with the screen on it stays SCREEN_ON while
 * Battery Saver, quiet hours or the battery level change what alerts, previews and privacy output
 * may do. [dim] is part of it because entering or leaving a dimmed quiet window changes the
 * brightness with no verdict changing at all.
 */
internal data class GuardPermissions(
    val ambient: Boolean,
    val alert: Boolean,
    val preview: Boolean,
    val privacy: Boolean,
    val dim: Float = 1f,
)

internal fun GuardState.permissions(dim: Float = 1f): GuardPermissions = GuardPermissions(
    ambient = suppression() == null,
    alert = alertSuppression() == null,
    preview = previewSuppressionReason() == null,
    privacy = alertSuppression() == null,
    dim = dim,
)

internal enum class GuardRefresh { NONE, SEND, SEND_AND_ARM }

/**
 * What a guard re-check does. It sends when the displayed reason or any permission changed since
 * [plannedPermissions], the ones the last send planned with, so a change hidden behind an
 * unchanged reason still reaches the renderer. Only the reason clearing can arm, and only with
 * [armOnRelease] (the screen going off, the phone laid face down); a permission change alone sends
 * unarmed.
 */
internal fun guardRefresh(
    shownReason: Suppression?,
    plannedPermissions: GuardPermissions?,
    guards: GuardState,
    armOnRelease: Boolean,
    dim: Float = 1f,
): GuardRefresh {
    val reason = guards.suppression()
    val reasonChanged = reason != shownReason
    return when {
        reasonChanged && armOnRelease && reason == null -> GuardRefresh.SEND_AND_ARM
        reasonChanged || guards.permissions(dim) != plannedPermissions -> GuardRefresh.SEND
        else -> GuardRefresh.NONE
    }
}

/** Manual previews intentionally bypass only the face-down gate, matching [outputSuppression]. */
internal fun GuardState.previewSuppressionReason(): Suppression? =
    copy(faceDownOnly = false).alertSuppression()

internal enum class SettingsSuppressionSection { GLOW, PAUSE }

/** Routes the live explanation to the settings group that owns the condition. */
internal fun Suppression.settingsSection(): SettingsSuppressionSection = when (this) {
    Suppression.SCREEN_ON, Suppression.NOT_FACE_DOWN -> SettingsSuppressionSection.GLOW
    Suppression.QUIET_HOURS, Suppression.POWER_SAVER, Suppression.LOW_BATTERY ->
        SettingsSuppressionSection.PAUSE
}

/**
 * The low-battery warning is about the battery, so Battery Saver and the low-battery pause do not
 * hold it back: with either on it could never show. Every other guard still applies to it.
 */
internal fun GuardState.forBatteryWarning(): GuardState = copy(saverGuard = false, batteryGuard = false)

/**
 * Manual finite previews bypass only the face-down gate; every power/safety guard still applies.
 * The low-battery warning ([batteryWarning]) bypasses only the two battery pauses.
 */
internal fun GuardState.outputSuppression(
    hasTransientAlert: Boolean,
    activeAlertSource: AlertSource?,
    batteryWarning: Boolean = false,
): Suppression? {
    val effective = when {
        activeAlertSource == AlertSource.PREVIEW -> copy(faceDownOnly = false)
        batteryWarning -> forBatteryWarning()
        else -> this
    }
    return if (hasTransientAlert) effective.alertSuppression() else effective.suppression()
}

/**
 * Whether a "While open" hold must be rebuilt. The same app with the same rule keeps its look (a
 * random colour is not re-rolled every poll); the same app with an edited, reordered or different
 * rule takes the new look straight away instead of waiting for the app to change.
 */
internal fun foregroundHoldNeedsUpdate(currentPkg: String?, currentRule: AppRule?, pkg: String, rule: AppRule) =
    currentPkg != pkg || currentRule != rule
