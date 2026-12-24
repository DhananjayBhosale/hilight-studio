package com.hilight.studio

import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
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
        SmallButton(
            stringResource(if (playing) R.string.common_stop else R.string.common_test),
            modifier = Modifier.testTimeLeft(playing),
        ) {
            if (playing) store.stopPreview() else launchPreview(look(), durationMs, key)
        }
    }
    PixelCard {
        Text(stringResource(R.string.device_signals_description), style = MaterialTheme.typography.bodySmall)
        Unfold(
            open = settings.chargingEnabled,
            control = {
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
            },
        ) {
            ToggleRow(stringResource(R.string.device_signals_gauge), settings.chargingGauge) {
                store.deviceSignals.updateSettings { s -> s.copy(chargingGauge = it) }
            }
            // The gauge has one look of its own, so the style choice folds away under its description.
            Unfold(
                open = settings.chargingGauge || settings.chargingPattern != Pattern.RAINBOW,
                control = {
                    Unfold(
                        open = !settings.chargingGauge,
                        control = {
                            Text(stringResource(if (settings.chargingGauge) R.string.device_signals_gauge_description else R.string.device_signals_charging_description), style = MaterialTheme.typography.bodySmall)
                        },
                    ) {
                        Text(stringResource(R.string.device_signals_charging_style))
                        PatternCarousel(
                            selected = settings.chargingPattern,
                            options = chargingPatterns,
                            onSelect = { pattern -> store.deviceSignals.updateSettings { it.copy(chargingPattern = pattern) } },
                        )
                    }
                },
            ) {
                Unfold(
                    open = !settings.chargingColorByLevel,
                    control = {
                        ToggleRow(stringResource(R.string.device_signals_charging_by_level), settings.chargingColorByLevel) {
                            store.deviceSignals.updateSettings { s -> s.copy(chargingColorByLevel = it) }
                        }
                    },
                ) {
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
            stringResource(R.string.device_signals_low_battery), settings.lowBatteryEnabled,
            trailing = {
                test(DeviceSignals.OWNER_LOW_BATTERY, DeviceSignals.LOW_BATTERY_DURATION_MS) { lowBatteryLook }
            },
        ) {
            store.deviceSignals.updateSettings { s -> s.copy(lowBatteryEnabled = it) }
        }
        Unfold(
            open = settings.dndEnabled,
            control = {
                ToggleRow(
                    stringResource(R.string.device_signals_dnd), settings.dndEnabled,
                    trailing = {
                        test(DeviceSignals.OWNER_DND, DeviceSignals.SIGNAL_DURATION_MS) { dndSignalLook(settings) }
                    },
                ) {
                    store.deviceSignals.updateSettings { s -> s.copy(dndEnabled = it) }
                }
            },
        ) {
            Text(stringResource(R.string.device_signals_dnd_description), style = MaterialTheme.typography.bodySmall)
            ColorPicker(settings.dndColor, { color -> store.deviceSignals.updateSettings { it.copy(dndColor = color) } })
        }
        Unfold(
            open = settings.callsEnabled,
            control = {
                ToggleRow(
                    stringResource(R.string.device_signals_calls), settings.callsEnabled,
                    trailing = {
                        test(DeviceSignals.OWNER_CALL, DeviceSignals.CALL_DURATION_MS) { callSignalLook(settings) }
                    },
                ) {
                    store.deviceSignals.updateSettings { s -> s.copy(callsEnabled = it) }
                }
            },
        ) {
            Text(stringResource(R.string.device_signals_calls_description), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.device_signals_call_style))
            Unfold(
                open = settings.callPattern != Pattern.RAINBOW,
                control = {
                    PatternCarousel(
                        selected = settings.callPattern,
                        options = callPatterns,
                        onSelect = { pattern -> store.deviceSignals.updateSettings { it.copy(callPattern = pattern) } },
                    )
                },
            ) {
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
