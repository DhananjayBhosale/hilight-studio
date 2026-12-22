package com.hilight.studio

import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt

@Composable
fun DeviceSignalsSection(store: Store, accessNeeded: Boolean, onOpenAccess: () -> Unit) {
    val settings by store.deviceSignals.settings.collectAsStateWithLifecycle()
    val previewKey by store.previewKey.collectAsStateWithLifecycle()
    val launchPreview = rememberPreviewLauncher(store)
    // Plays the look the real signal would show now, or stops it while it plays.
    val test: @Composable (String, Int, () -> Ambient) -> Unit = { key, durationMs, look ->
        val playing = previewKey == key
        SmallButton(stringResource(if (playing) R.string.common_stop else R.string.common_test)) {
            if (playing) store.stopPreview() else launchPreview(look(), durationMs, key)
        }
    }
    PixelCard {
        Text(stringResource(R.string.device_signals_description), style = MaterialTheme.typography.bodySmall)
        ToggleRow(
            stringResource(R.string.device_signals_charging), settings.chargingEnabled,
            trailing = {
                test(DeviceSignals.OWNER_CHARGING, DeviceSignals.SIGNAL_DURATION_MS) {
                    chargingLook(settings, store.deviceSignals.currentBatteryPercent())
                }
            },
        ) {
            store.deviceSignals.updateSettings { s -> s.copy(chargingEnabled = it) }
        }
        if (settings.chargingEnabled) {
            ToggleRow(stringResource(R.string.device_signals_gauge), settings.chargingGauge) {
                store.deviceSignals.updateSettings { s -> s.copy(chargingGauge = it) }
            }
            Text(stringResource(if (settings.chargingGauge) R.string.device_signals_gauge_description else R.string.device_signals_charging_description), style = MaterialTheme.typography.bodySmall)
            if (!settings.chargingGauge) {
                Text(stringResource(R.string.device_signals_charging_style))
                PatternCarousel(
                    selected = settings.chargingPattern,
                    options = chargingPatterns,
                    onSelect = { pattern -> store.deviceSignals.updateSettings { it.copy(chargingPattern = pattern) } },
                )
            }
            if (settings.chargingGauge || settings.chargingPattern != Pattern.RAINBOW) {
                ToggleRow(stringResource(R.string.device_signals_charging_by_level), settings.chargingColorByLevel) {
                    store.deviceSignals.updateSettings { s -> s.copy(chargingColorByLevel = it) }
                }
                if (!settings.chargingColorByLevel) {
                    ColorPicker(settings.chargingColor, { color -> store.deviceSignals.updateSettings { it.copy(chargingColor = color) } }, stringResource(R.string.device_signals_charging_color))
                }
            }
            ColorPicker(settings.chargedColor, { color -> store.deviceSignals.updateSettings { it.copy(chargedColor = color) } }, stringResource(R.string.device_signals_charged_color))
            PixelSlider(
                stringResource(R.string.device_signals_charged_level),
                settings.fullPercent.toFloat(),
                CHARGED_LEVEL_RANGE,
                { level ->
                    store.deviceSignals.updateSettings { it.copy(fullPercent = chargedLevelFromSlider(level)) }
                },
                steps = 9,
            ) { stringResource(R.string.common_percent, it.roundToInt()) }
        }
        ToggleRow(
            stringResource(R.string.device_signals_dnd), settings.dndEnabled,
            trailing = {
                test(DeviceSignals.OWNER_DND, DeviceSignals.SIGNAL_DURATION_MS) { dndSignalLook(settings) }
            },
        ) {
            store.deviceSignals.updateSettings { s -> s.copy(dndEnabled = it) }
        }
        if (settings.dndEnabled) {
            Text(stringResource(R.string.device_signals_dnd_description), style = MaterialTheme.typography.bodySmall)
            ColorPicker(settings.dndColor, { color -> store.deviceSignals.updateSettings { it.copy(dndColor = color) } })
        }
        ToggleRow(
            stringResource(R.string.device_signals_calls), settings.callsEnabled,
            trailing = {
                test(DeviceSignals.OWNER_CALL, DeviceSignals.CALL_DURATION_MS) { callSignalLook(settings) }
            },
        ) {
            store.deviceSignals.updateSettings { s -> s.copy(callsEnabled = it) }
        }
        if (settings.callsEnabled) {
            Text(stringResource(R.string.device_signals_calls_description), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.device_signals_call_style))
            PatternCarousel(
                selected = settings.callPattern,
                options = callPatterns,
                onSelect = { pattern -> store.deviceSignals.updateSettings { it.copy(callPattern = pattern) } },
            )
            if (settings.callPattern != Pattern.RAINBOW) {
                ColorPicker(settings.callColor, { color -> store.deviceSignals.updateSettings { it.copy(callColor = color) } })
            }
        }
        if (accessNeeded) {
            FilledTonalButton(onClick = onOpenAccess) {
                ButtonLabel(stringResource(R.string.setup_open_notif_access), maxLines = 2)
            }
        }
    }
}
