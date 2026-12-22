package com.hilight.studio

import kotlin.math.roundToLong

/**
 * Parses a typed duration in seconds into milliseconds, or null when it is not a number or lies
 * outside [minMs]..[maxMs]. Out of range is refused rather than clamped, so what the user typed is
 * what gets saved, and the slider's active safety gate stays authoritative.
 */
internal fun parseDurationSeconds(
    text: String,
    minMs: Int,
    maxMs: Int,
): Int? {
    val seconds = text.trim().replace(',', '.').toDoubleOrNull() ?: return null
    if (!seconds.isFinite()) return null
    // Rounding gives predictable millisecond precision, and to a Long it saturates on huge input.
    val millis = (seconds * 1_000.0).roundToLong()
    return if (millis in minMs.toLong()..maxMs.toLong()) millis.toInt() else null
}

/** [ms] as a bare number of seconds, the form the exact-seconds field takes: "0.15", "8". */
internal fun secondsText(ms: Float): String =
    "%.2f".format(ms / 1_000f).trimEnd('0').trimEnd('.', ',')
