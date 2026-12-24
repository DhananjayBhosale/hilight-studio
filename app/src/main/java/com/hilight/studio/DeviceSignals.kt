package com.hilight.studio

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/** Optional signals, independent of existing app rules and disabled for existing installations. */
data class DeviceSignalSettings(
    val chargingEnabled: Boolean = false,
    val chargingColor: Int = 0xFF2979FF.toInt(),
    val chargedColor: Int = 0xFF00E676.toInt(),
    val fullPercent: Int = 100,
    val chargingGauge: Boolean = false,
    val chargingPattern: Pattern = Pattern.BLINK,
    /** Charging color moves from red at empty to green at full instead of [chargingColor]. */
    val chargingColorByLevel: Boolean = false,
    val dndEnabled: Boolean = false,
    val dndColor: Int = 0xFF7C4DFF.toInt(),
    val callsEnabled: Boolean = false,
    val callColor: Int = 0xFF00E676.toInt(),
    val callPattern: Pattern = Pattern.PULSE,
    val lowBatteryEnabled: Boolean = false,
)

/** Single-color effects and rainbow need no extra palette or per-LED editor. */
internal val chargingPatterns = listOf(
    Pattern.BLINK, Pattern.SOLID, Pattern.BREATHE, Pattern.PULSE, Pattern.HEARTBEAT,
    Pattern.CHASE, Pattern.COMET, Pattern.WAVE, Pattern.RAINBOW,
    Pattern.METER, Pattern.BOUNCE, Pattern.RADAR, Pattern.CONVERGE,
)

internal fun chargingPatternOf(key: String?): Pattern =
    chargingPatterns.firstOrNull { it.key == key } ?: Pattern.BLINK

/** Calls offer the same single-color effects. Unknown or missing keys keep the original Pulse. */
internal val callPatterns = chargingPatterns

internal fun callPatternOf(key: String?): Pattern =
    callPatterns.firstOrNull { it.key == key } ?: Pattern.PULSE

internal fun callSignalLook(settings: DeviceSignalSettings): Ambient {
    val pattern = callPatternOf(settings.callPattern.key)
    return Ambient(
        pattern = pattern,
        color = settings.callColor,
        speedMs = when (pattern) {
            Pattern.PULSE -> 1000
            Pattern.HEARTBEAT -> 1200
            Pattern.RAINBOW -> 2000
            else -> 600
        },
    )
}

/**
 * Battery-level color: hue runs from red (0%) through amber to green (100%), fully saturated, so
 * the array shows how far charging has come (tester request 2026-10-13).
 */
internal fun batteryLevelColor(percent: Int): Int {
    val hue = 120f * percent.coerceIn(0, 100) / 100f
    val red = if (hue <= 60f) 255 else (255 * (120f - hue) / 60f).toInt()
    val green = if (hue >= 60f) 255 else (255 * hue / 60f).toInt()
    return (0xFF shl 24) or (red shl 16) or (green shl 8)
}

/** The color shown while charging and below the full threshold. */
internal fun chargingColorAt(settings: DeviceSignalSettings, percent: Int): Int =
    if (settings.chargingColorByLevel) batteryLevelColor(percent) else settings.chargingColor

internal fun chargingSignalLook(settings: DeviceSignalSettings, percent: Int): Ambient = Ambient(
    pattern = if (percent >= settings.fullPercent) Pattern.SOLID else chargingPatternOf(settings.chargingPattern.key),
    color = if (percent >= settings.fullPercent) settings.chargedColor else chargingColorAt(settings, percent),
    speedMs = when (settings.chargingPattern) {
        Pattern.HEARTBEAT -> 1200
        Pattern.RAINBOW -> 2000
        else -> 600
    },
)

/** The "Charged level" slider offers 50 to 100% in steps of 5; a lower saved level stays valid. */
internal val CHARGED_LEVEL_RANGE = 50f..100f
internal const val CHARGED_LEVEL_STEP = 5

internal fun chargedLevelFromSlider(value: Float): Int =
    ((value / CHARGED_LEVEL_STEP).roundToInt() * CHARGED_LEVEL_STEP).coerceIn(50, 100)

/** A static, finite bar; the existing renderer handles the normal brightness/duty limits. */
internal fun chargingGaugeLook(settings: DeviceSignalSettings, percent: Int): Ambient {
    val level = percent.coerceIn(0, 100)
    val color = if (level >= settings.fullPercent) settings.chargedColor else chargingColorAt(settings, level)
    return Ambient(pattern = Pattern.CUSTOM, perLed = List(LED_COUNT) { index ->
        val fraction = (level * LED_COUNT / 100f - index).coerceIn(0f, 1f)
        fun channel(shift: Int) = (((color ushr shift) and 255) * fraction).toInt()
        (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    })
}

/** The one charging light, for the real signal and its Test alike. */
internal fun chargingLook(settings: DeviceSignalSettings, percent: Int): Ambient =
    if (settings.chargingGauge) chargingGaugeLook(settings, percent) else chargingSignalLook(settings, percent)

internal fun dndSignalLook(settings: DeviceSignalSettings): Ambient =
    Ambient(pattern = Pattern.PULSE, color = settings.dndColor, speedMs = 1000)

/** Three red blinks. */
internal val lowBatteryLook = Ambient(pattern = Pattern.BLINK, color = 0xFFFF0000.toInt(), speedMs = 600)

internal const val LOW_BATTERY_PERCENT = 15

/**
 * One warning each time an unplugged phone runs down to the low level. A phone that is already low
 * when HiLight starts gets none, and a warning the guards held back stays due until it has shown.
 */
internal class LowBatteryEvents {
    private var armed = false

    fun due(plugged: Boolean, percent: Int, low: Int): Boolean {
        if (percent !in 0..100) return false
        if (percent > low) { armed = true; return false }
        return armed && !plugged
    }

    fun shown() { armed = false }
    fun reset() { armed = false }
}

/** Do Not Disturb and calls reach HiLight only through its notification listener. */
internal fun DeviceSignalSettings.needsNotificationAccess(hasAccess: Boolean): Boolean =
    !hasAccess && (dndEnabled || callsEnabled)

/** First observation primes the controller; reopening the app is not a plug-in event. */
internal class ChargingGaugeEvents {
    private var previousPlugged: Boolean? = null
    private var fullReported = false

    fun observe(plugged: Boolean, percent: Int, fullPercent: Int): Boolean {
        if (percent !in 0..100) return false
        val wasPlugged = previousPlugged
        previousPlugged = plugged
        val full = percent >= fullPercent.coerceIn(1, 100)
        if (wasPlugged == null) {
            fullReported = plugged && full
            return false
        }
        if (!plugged) { fullReported = false; return false }
        val signal = !wasPlugged || (full && !fullReported)
        if (full) fullReported = true
        return signal
    }

    fun reset() { previousPlugged = null; fullReported = false }
}

internal fun dndWasActivated(previous: Int?, current: Int): Boolean =
    previous == NotificationManager.INTERRUPTION_FILTER_ALL && current in listOf(
        NotificationManager.INTERRUPTION_FILTER_PRIORITY,
        NotificationManager.INTERRUPTION_FILTER_ALARMS,
        NotificationManager.INTERRUPTION_FILTER_NONE,
    )

/**
 * Whether Respect DND holds signals back. The listener's [observed] filter wins; before it has
 * reported (or without notification access at all) the system's [current] filter decides, which needs
 * no access. Only when even that is unknown or throws does Respect DND fail closed: it must never
 * become permission to light up.
 *
 * An UNKNOWN observation is what the listener leaves behind when it disconnects (access revoked, or
 * the system unbinding it). It says nothing about DND, so it falls back to the system's filter like
 * no observation at all; otherwise every charging and call signal stayed dark until the process died.
 */
internal fun dndBlocksSignals(observed: Int?, current: () -> Int? = { null }): Boolean {
    val filter = observed?.takeIf { it != NotificationManager.INTERRUPTION_FILTER_UNKNOWN }
        ?: runCatching(current).getOrNull()
    return filter != NotificationManager.INTERRUPTION_FILTER_ALL
}

/** Main-thread controller. The Store callback owns guard checks, arbitration and finite playback. */
class DeviceSignals(
    context: Context,
    private val show: (owner: String, look: Ambient, durationMs: Int) -> Boolean,
    private val cancel: (owner: String) -> Unit,
    /** Do Not Disturb may have changed; runs before its own signal is shown. */
    private val onFilterChanged: () -> Unit = {},
) {
    private val app = context.applicationContext
    private val prefs = TypeSafePreferences(app.getSharedPreferences("hilight", Context.MODE_PRIVATE))
    private val handler = Handler(Looper.getMainLooper())
    private val mutableSettings = MutableStateFlow(DeviceSignalSettings(
        chargingEnabled = prefs.getBoolean("signals.chargingEnabled", false),
        chargingColor = prefs.getInt("signals.chargingColor", 0xFF2979FF.toInt()),
        chargedColor = prefs.getInt("signals.chargedColor", 0xFF00E676.toInt()),
        fullPercent = prefs.getInt("signals.fullPercent", 100).coerceIn(1, 100),
        chargingGauge = prefs.getBoolean("signals.chargingGauge", false),
        chargingPattern = chargingPatternOf(prefs.getString("signals.chargingPattern", null)),
        chargingColorByLevel = prefs.getBoolean("signals.chargingColorByLevel", false),
        dndEnabled = prefs.getBoolean("signals.dndEnabled", false),
        dndColor = prefs.getInt("signals.dndColor", 0xFF7C4DFF.toInt()),
        callsEnabled = prefs.getBoolean("signals.callsEnabled", false),
        callColor = prefs.getInt("signals.callColor", 0xFF00E676.toInt()),
        callPattern = callPatternOf(prefs.getString("signals.callPattern", null)),
        lowBatteryEnabled = prefs.getBoolean("signals.lowBatteryEnabled", false),
    ))
    val settings: StateFlow<DeviceSignalSettings> = mutableSettings.asStateFlow()
    private var masterEnabled = false
    private var registered = false
    private var plugged = false
    private var batteryPercent = -1
    private val gaugeEvents = ChargingGaugeEvents()
    private var previousFilter: Int? = null
    val inDoNotDisturb: Boolean
        get() = previousFilter == NotificationManager.INTERRUPTION_FILTER_PRIORITY ||
            previousFilter == NotificationManager.INTERRUPTION_FILTER_ALARMS ||
            previousFilter == NotificationManager.INTERRUPTION_FILTER_NONE
    /** Blocks DND-respecting output unless the listener, or failing that the system, says DND is off. */
    val shouldSuppressForDnd: Boolean
        get() = dndBlocksSignals(previousFilter) {
            app.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter
        }
    private var pulseScheduled = false
    private val pulse = object : Runnable {
        override fun run() {
            pulseScheduled = false
            if (!masterEnabled || !settings.value.chargingEnabled || !plugged || batteryPercent < 0) return
            if (settings.value.chargingGauge) return
            show(OWNER_CHARGING, chargingLook(settings.value, batteryPercent), SIGNAL_DURATION_MS)
            // A normal Handler deliberately does not wake a sleeping device.
            pulseScheduled = true
            handler.postDelayed(this, CHARGING_INTERVAL_MS)
        }
    }
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_BATTERY_CHANGED) return
            val wasFull = batteryPercent >= settings.value.fullPercent
            batteryPercent = percentOf(intent)
            plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            val showGauge = gaugeEvents.observe(plugged, batteryPercent, settings.value.fullPercent)
            if (!plugged || batteryPercent < 0) stopCharging()
            else if (settings.value.chargingGauge) {
                if (showGauge) show(OWNER_CHARGING, chargingLook(settings.value, batteryPercent), SIGNAL_DURATION_MS)
            }
            else if (!pulseScheduled || wasFull != (batteryPercent >= settings.value.fullPercent)) {
                stopCharging()
                pulse.run()
            }
        }
    }

    private val lowBattery = LowBatteryEvents()
    private var lowBatteryRegistered = false
    private val lowBatteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_BATTERY_CHANGED) return
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            if (lowBattery.due(plugged, percentOf(intent), LOW_BATTERY_PERCENT) &&
                show(OWNER_LOW_BATTERY, lowBatteryLook, LOW_BATTERY_DURATION_MS)) lowBattery.shown()
        }
    }

    /** The phone's battery level now, for a Test; 100 when Android does not say. */
    fun currentBatteryPercent(): Int =
        app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.let(::percentOf)?.takeIf { it >= 0 } ?: 100

    /** 0 to 100, or -1 when [battery] carries no level. */
    private fun percentOf(battery: Intent): Int {
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        return if (level >= 0 && scale > 0) (level.toLong() * 100 / scale).toInt().coerceIn(0, 100) else -1
    }

    fun updateSettings(transform: (DeviceSignalSettings) -> DeviceSignalSettings) {
        val old = settings.value
        val proposed = transform(old)
        val next = proposed.copy(
            fullPercent = proposed.fullPercent.coerceIn(1, 100),
            chargingPattern = chargingPatternOf(proposed.chargingPattern.key),
            callPattern = callPatternOf(proposed.callPattern.key),
        )
        if (old == next) return
        prefs.edit()
            .putBoolean("signals.chargingEnabled", next.chargingEnabled)
            .putInt("signals.chargingColor", next.chargingColor)
            .putInt("signals.chargedColor", next.chargedColor)
            .putInt("signals.fullPercent", next.fullPercent)
            .putBoolean("signals.chargingGauge", next.chargingGauge)
            .putString("signals.chargingPattern", next.chargingPattern.key)
            .putBoolean("signals.chargingColorByLevel", next.chargingColorByLevel)
            .putBoolean("signals.dndEnabled", next.dndEnabled)
            .putInt("signals.dndColor", next.dndColor)
            .putBoolean("signals.callsEnabled", next.callsEnabled)
            .putInt("signals.callColor", next.callColor)
            .putString("signals.callPattern", next.callPattern.key)
            .putBoolean("signals.lowBatteryEnabled", next.lowBatteryEnabled)
            .apply()
        mutableSettings.value = next
        if (!next.dndEnabled) cancel(OWNER_DND)
        if (!next.callsEnabled) cancel(OWNER_CALL)
        syncBatteryRegistration()
        syncLowBatteryRegistration()
        if (old.chargingColor != next.chargingColor || old.chargedColor != next.chargedColor ||
            old.fullPercent != next.fullPercent || old.chargingGauge != next.chargingGauge ||
            old.chargingPattern != next.chargingPattern ||
            old.chargingColorByLevel != next.chargingColorByLevel) {
            stopCharging()
            if (next.chargingGauge) {
                if (masterEnabled && next.chargingEnabled && plugged && batteryPercent >= 0) {
                    show(OWNER_CHARGING, chargingLook(next, batteryPercent), SIGNAL_DURATION_MS)
                }
            } else pulse.run()
        }
    }

    fun setMasterEnabled(enabled: Boolean) {
        masterEnabled = enabled
        syncBatteryRegistration()
        syncLowBatteryRegistration()
        if (!enabled) {
            cancel(OWNER_DND)
            cancel(OWNER_CALL)
        }
    }

    fun onInterruptionFilterChanged(filter: Int) {
        val activated = dndWasActivated(previousFilter, filter)
        previousFilter = filter
        onFilterChanged()
        if (masterEnabled && settings.value.dndEnabled && activated) {
            show(OWNER_DND, dndSignalLook(settings.value), SIGNAL_DURATION_MS)
        }
    }

    private fun syncBatteryRegistration() {
        val shouldRegister = masterEnabled && settings.value.chargingEnabled
        if (shouldRegister && !registered) {
            registered = true
            app.registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_NOT_EXPORTED)
        } else if (!shouldRegister) {
            if (registered) {
                app.unregisterReceiver(batteryReceiver)
                registered = false
            }
            plugged = false
            batteryPercent = -1
            gaugeEvents.reset()
            stopCharging()
        }
    }

    private fun syncLowBatteryRegistration() {
        val wanted = masterEnabled && settings.value.lowBatteryEnabled
        if (wanted == lowBatteryRegistered) return
        lowBatteryRegistered = wanted
        if (wanted) {
            app.registerReceiver(lowBatteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_NOT_EXPORTED)
        } else {
            app.unregisterReceiver(lowBatteryReceiver)
            lowBattery.reset()
            cancel(OWNER_LOW_BATTERY)
        }
    }

    private fun stopCharging() {
        handler.removeCallbacks(pulse)
        pulseScheduled = false
        cancel(OWNER_CHARGING)
    }

    companion object {
        const val OWNER_CHARGING = "device-signal:charging"
        const val OWNER_DND = "device-signal:dnd"
        const val OWNER_CALL = "device-signal:call"
        const val OWNER_LOW_BATTERY = "device-signal:low-battery"
        const val SIGNAL_DURATION_MS = 2000

        /** Three blinks of [lowBatteryLook]. */
        const val LOW_BATTERY_DURATION_MS = 1800

        /** One stretch of the call light, which a ringing call renews every 2 seconds. */
        const val CALL_DURATION_MS = 2500
        private const val CHARGING_INTERVAL_MS = 15_000L
    }
}
