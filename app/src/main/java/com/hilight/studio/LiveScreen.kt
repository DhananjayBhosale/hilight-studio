package com.hilight.studio

import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Flare
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Nightlight
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable

/**
 * Explains what the safety limits are doing, so dark lights never look like a fault.
 *
 * The countdown ticks locally between status polls, which arrive about every 1.5 s.
 */
@Composable
internal fun SafetyState(light: MainLight, current: Boolean, litUntil: Long, onLightAgain: () -> Unit) {
    when (light) {
        MainLight.RESTING -> Caption(stringResource(R.string.live_safety_resting))
        MainLight.AUTO_OFF -> CaptionAction(
            text = stringResource(R.string.live_safety_timed_out),
            button = stringResource(R.string.live_light_again),
            onClick = onLightAgain,
        )
        MainLight.LIT -> {
            // Rounded up, so the last second reads 1 and not 0.
            val secondsLeft = { (litUntil - SystemClock.elapsedRealtime() + 999) / 1000 }
            var seconds by remember { mutableLongStateOf(secondsLeft().coerceAtLeast(1)) }
            // Ticks only while the screen is started, and stops at zero (N-17). A line on its way out
            // keeps the time it had: switching off ends the light time at once.
            val lifecycleOwner = LocalLifecycleOwner.current
            LaunchedEffect(litUntil, current, lifecycleOwner) {
                if (current) lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    var left = secondsLeft()
                    while (left > 0) {
                        seconds = left
                        delay(500)
                        left = secondsLeft()
                    }
                }
            }
            Caption(stringResource(R.string.live_safety_countdown, seconds))
        }
        else -> Unit
    }
}

/**
 * White-light effects have no colour of their own, so give their tiles a readable accent.
 *
 * Keyed on the pattern rather than on the tile's label, which is translated now: comparing a label
 * against the English word "Rainbow" would have picked the wrong accent in every other language.
 */
@Composable
private fun tileAccent(pattern: Pattern, color: Int): Color = when {
    color != 0xFFFFFFFF.toInt() -> Color(color)
    pattern == Pattern.RAINBOW -> Color(0xFF7C4DFF)
    else -> Color(0xFFFFB300)
}

/** The line under the headline: what to do next, or what a test shows. */
private enum class LiveHint { NO_ARRAY, NO_RENDERER, TAKE_OVER, RULES_ONLY, CHOOSE_STYLE, LOOK }

/** Home surface: the phone itself, the master switch, and one-tap effects. */
@Composable
fun LiveScreen(
    store: Store,
    onOpenSetup: () -> Unit,
    onOpenStyle: () -> Unit,
    onOpenApps: () -> Unit,
) {
    val launchPreview = rememberPreviewLauncher(store)
    val enabled by store.enabled.collectAsStateWithLifecycle()
    val ambient by store.ambient.collectAsStateWithLifecycle()
    val status by store.status.collectAsStateWithLifecycle()
    val rules by store.rules.collectAsStateWithLifecycle()
    val suppression by store.suppression.collectAsStateWithLifecycle()
    val privacyRules by store.privacyRules.collectAsStateWithLifecycle()
    val previewLook by store.previewLook.collectAsStateWithLifecycle()

    // Testers saw "HiLight · <look>" with nothing lit. The headline now says when no renderer is
    // connected, or a guard is holding the array dark, instead of following the switch alone.
    val connected = store.isRendererConnectedForUi(status)
    val windowUntil by store.ambientWindowUntil.collectAsStateWithLifecycle()
    val statusReadAt = remember(status) { SystemClock.elapsedRealtime() }
    val litUntil = mainStyleLitUntil(status, windowUntil, statusReadAt)
    val light = mainLight(
        connected = connected,
        enabled = enabled,
        suppressed = suppression != null,
        resting = status.resting,
        pattern = ambient.pattern,
        timedOut = !rememberBeforeElapsed(litUntil),
    )
    val profile = rememberDeviceProfile()
    // A real model name is not translated; only the fallback profile has a resource to read.
    val modelName = profile.labelRes?.let { stringResource(it) } ?: profile.label

    PixelCard(tone = 0) {
        // while a test is running the hero shows the test, not the ambient look
        val shown = previewLook ?: ambient
        // The look animates on the array only while its window is open or a Test plays; otherwise
        // the hero holds a still frame instead of redrawing every frame (FAIL-7).
        val windowOpen = rememberBeforeElapsed(windowUntil)
        DeviceHero(
            pattern = if (enabled) shown.pattern else Pattern.OFF,
            cfg = shown,
            active = enabled && connected,
            profile = profile,
            animate = previewLook != null || windowOpen,
        )
        val headline = when {
            !profile.hasHiLight -> stringResource(R.string.live_status_unavailable)
            !connected -> stringResource(R.string.live_status_not_connected)
            light == MainLight.PAUSED -> stringResource(
                R.string.live_status_paused,
                suppression?.let { stringResource(it.shortRes) }.orEmpty(),
            )
            light == MainLight.OFF -> stringResource(R.string.live_status_system)
            light == MainLight.RESTING -> stringResource(R.string.live_status_resting)
            light == MainLight.RULES_ONLY -> stringResource(
                R.string.live_status_on,
                stringResource(R.string.live_rules_only),
            )
            else -> stringResource(
                if (light == MainLight.AUTO_OFF) R.string.live_status_auto_off
                else R.string.live_status_on,
                stringResource(ambient.pattern.labelRes),
            )
        }
        val hint = when {
            !profile.hasHiLight -> LiveHint.NO_ARRAY
            light == MainLight.NOT_CONNECTED -> LiveHint.NO_RENDERER
            light == MainLight.OFF -> LiveHint.TAKE_OVER
            light == MainLight.RULES_ONLY ->
                if (rules.any { it.enabled } || privacyRules.any { it.enabled }) LiveHint.RULES_ONLY
                else LiveHint.CHOOSE_STYLE
            // Only while something is lit; turning a dark phone over shows nothing.
            light == MainLight.LIT || previewLook != null -> LiveHint.LOOK
            else -> null
        }
        Column {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SwapText(
                    headline,
                    // Weighted so the status line is the thing that wraps. Unweighted, both children
                    // competed for the row and Japanese — where this line runs half again as long as
                    // the English — squeezed the model name into a two-line sliver against the edge.
                    modifier = Modifier.weight(1f, fill = false),
                ) { Text(it, style = MaterialTheme.typography.titleMedium) }
                Spacer(Modifier.width(8.dp))
                Caption(modelName)
            }
            Reveal(hint) { shownHint ->
                when (shownHint) {
                    LiveHint.NO_ARRAY -> Caption(stringResource(R.string.live_hint_no_array, modelName))
                    LiveHint.NO_RENDERER -> CaptionAction(
                        text = stringResource(R.string.live_hint_no_renderer),
                        button = stringResource(R.string.live_status_open_setup),
                        tonal = false,
                        onClick = onOpenSetup,
                    )
                    LiveHint.TAKE_OVER -> Caption(stringResource(R.string.live_hint_take_over))
                    LiveHint.RULES_ONLY -> Caption(stringResource(R.string.live_hint_rules_only))
                    LiveHint.CHOOSE_STYLE -> CaptionAction(
                        text = stringResource(R.string.live_hint_rules_only),
                        button = stringResource(R.string.live_choose_style),
                        onClick = onOpenStyle,
                    )
                    LiveHint.LOOK -> Caption(stringResource(R.string.live_hint_look))
                }
            }
        }
    }

    PixelCard(tone = 2) {
        Column {
            PixelToggleRow(
                title = stringResource(R.string.live_toggle),
                subtitle = null,
                checked = enabled,
                onChange = { store.setEnabled(it) },
            )
            Reveal(suppression) {
                // The full explanation, not the tile's two-word form in Suppression.shortRes.
                Caption(
                    stringResource(
                        when (it) {
                            Suppression.QUIET_HOURS -> R.string.live_suppressed_quiet_hours
                            Suppression.LOW_BATTERY -> R.string.live_suppressed_low_battery
                            Suppression.POWER_SAVER -> R.string.live_suppressed_power_saver
                            Suppression.SCREEN_ON -> R.string.live_suppressed_screen_on
                            Suppression.NOT_FACE_DOWN -> R.string.live_suppressed_not_face_down
                        }
                    )
                )
            }
            Reveal(
                light.takeIf {
                    it == MainLight.LIT || it == MainLight.AUTO_OFF || it == MainLight.RESTING
                },
            ) { SafetyState(it, it == light, litUntil, onLightAgain = { store.pushCurrent() }) }
        }
    }

    // Each tile borrows its pattern's own name, so the label is a string resource id. Random is the
    // exception: a third of a row is too narrow for "Random colours".
    val tests: List<Triple<Int, ImageVector, Pair<Pattern, Int>>> = listOf(
        Triple(Pattern.RAINBOW.shortLabelRes, Icons.Rounded.AutoAwesome, Pattern.RAINBOW to 0xFFFFFFFF.toInt()),
        Triple(R.string.live_test_random, Icons.Rounded.Casino, Pattern.RANDOM to 0xFFFFFFFF.toInt()),
        Triple(Pattern.STROBE.shortLabelRes, Icons.Rounded.FlashOn, Pattern.STROBE to 0xFFFFFFFF.toInt()),
        Triple(Pattern.COMET.shortLabelRes, Icons.Rounded.Flare, Pattern.COMET to 0xFF00E5FF.toInt()),
        Triple(Pattern.PULSE.shortLabelRes, Icons.Rounded.Bolt, Pattern.PULSE to 0xFFFF1744.toInt()),
        Triple(Pattern.HEARTBEAT.shortLabelRes, Icons.Rounded.Favorite, Pattern.HEARTBEAT to 0xFFFF1744.toInt()),
        Triple(Pattern.BREATHE.shortLabelRes, Icons.Rounded.Nightlight, Pattern.BREATHE to 0xFF7C4DFF.toInt()),
        Triple(Pattern.WAVE.shortLabelRes, Icons.Rounded.Waves, Pattern.WAVE to 0xFF00E676.toInt()),
        Triple(Pattern.RADAR.shortLabelRes, Icons.Rounded.Radar, Pattern.RADAR to 0xFF00E5FF.toInt()),
    )

    val context = LocalContext.current.applicationContext
    val blockedReason = when {
        !profile.hasHiLight -> null
        !connected -> stringResource(R.string.test_not_connected)
        !enabled -> stringResource(R.string.live_tests_turn_on_first)
        else -> null
    }
    val showEffectBar = rememberActionBar(stringResource(R.string.live_use_style))
    val showUndo = rememberUndoBar()
    val styleChanged = stringResource(R.string.live_main_style_changed)

    PixelCard {
        SectionTitle(stringResource(R.string.live_tests_title))
        // Two per row at a large font size, so a label like "Rainbow" never splits mid-word (U-05).
        val perRow = if (largeFont()) 2 else 3
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            tests.chunked(perRow).forEach { row ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    row.forEach { (labelRes, icon, spec) ->
                        val effect = effectLook(spec.first, spec.second)
                        val effectName = stringResource(effect.pattern.labelRes)
                        PixelTile(
                            label = stringResource(labelRes),
                            icon = icon,
                            accent = tileAccent(spec.first, spec.second),
                            // The same "connected" the headline uses, so a tile is never live
                            // under "Not connected" (N-16).
                            enabled = enabled && connected,
                            modifier = Modifier.weight(1f),
                            playing = previewLook == effect,
                            blockedReason = blockedReason,
                            onBlocked = {
                                Toast.makeText(context, blockedReason, Toast.LENGTH_SHORT).show()
                            },
                        ) {
                            val played = launchPreview(
                                effect.pattern, effect.color, effect.speedMs, effect.brightness, 4_000,
                            )
                            if (played) showEffectBar(effectName) {
                                val before = store.ambient.value
                                // The new style first, so the old one can't flash between the two.
                                store.setAmbient(before.withEffect(effect))
                                store.stopPreview()
                                showUndo(styleChanged) { store.setAmbient(before) }
                            }
                        }
                    }
                    // A short last row keeps the same tile width as the rows above it.
                    repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }

    PixelCard {
        SectionTitle(
            stringResource(R.string.live_rules_title),
            trailing = {
                CountCaption(rules.count { it.enabled }) {
                    stringResource(R.string.live_rules_on_count, it)
                }
            },
        )
        if (rules.isEmpty()) {
            Button(onClick = onOpenApps, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                ButtonLabel(stringResource(R.string.rules_add), maxLines = 2)
            }
        } else {
            val openApps = stringResource(R.string.tab_apps)
            // Rows touch, so each can be 48 dp high for the finger without the list growing much.
            Column {
                rules.forEach { r -> LiveRuleRow(r, openApps, onOpenApps) }
            }
        }
    }
}

@Composable
private fun LiveRuleRow(rule: AppRule, clickLabel: String, onClick: () -> Unit) {
    val resources = LocalResources.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClickLabel = clickLabel, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            liveRuleTitle(ruleLabel(rule), rule.conversationName) { app, chat ->
                resources.getString(R.string.rules_editor_title_chat, app, chat)
            },
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
        )
        // One format string rather than three pieces joined with a dot, so a translator can put the
        // trigger first if that is the natural order.
        Text(
            if (!rule.enabled) stringResource(R.string.live_rule_off)
            else stringResource(
                R.string.live_rule_summary,
                if (rule.randomColor) stringResource(R.string.live_rule_random)
                else stringResource(rule.pattern.labelRes),
                stringResource(
                    if (rule.trigger == Trigger.NOTIFICATION) R.string.live_rule_notify
                    else R.string.live_rule_in_app
                ),
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = if (rule.enabled) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** True until the elapsed-realtime moment [untilElapsed], then false; recomposes only at the edge. */
@Composable
private fun rememberBeforeElapsed(untilElapsed: Long): Boolean {
    var before by remember(untilElapsed) {
        mutableStateOf(SystemClock.elapsedRealtime() < untilElapsed)
    }
    LaunchedEffect(untilElapsed) {
        val left = untilElapsed - SystemClock.elapsedRealtime()
        if (left > 0) delay(left)
        before = false
    }
    return before
}
