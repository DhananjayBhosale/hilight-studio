package com.hilight.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** The microphone and camera rules: a header card, then one lazy item for each rule. */
fun LazyListScope.privacyRules(
    rules: List<PrivacyRule>,
    /** Whether this rule's own test is playing, so its button says Stop. */
    isTesting: (PrivacyRule) -> Boolean,
    onAdd: () -> Unit,
    onToggle: (PrivacyRule) -> Unit,
    onEdit: (PrivacyRule) -> Unit,
    onTest: (PrivacyRule) -> Unit,
    onDelete: (PrivacyRule) -> Unit,
) {
    item(key = "privacy-header", contentType = "header") {
        PixelCard(listMotion(), tone = 2) {
            SectionTitle(stringResource(R.string.privacy_section_title))
            Button(onClick = onAdd, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                ButtonLabel(stringResource(R.string.privacy_add), maxLines = 3)
            }
        }
    }
    val usedKeys = HashSet<String>()
    rules.forEach { rule ->
        item(key = usedKeys.addUnique("privacy:${rule.id}"), contentType = "privacy") {
            PrivacyRuleCard(
                rule = rule,
                testing = isTesting(rule),
                onToggle = { onToggle(rule) },
                onEdit = { onEdit(rule) },
                onTest = { onTest(rule) },
                onDelete = { onDelete(rule) },
                modifier = listMotion(),
            )
        }
    }
}

@Composable
private fun PrivacyRuleCard(
    rule: PrivacyRule,
    testing: Boolean,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier,
) {
    PixelCard(modifier) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (rule.pattern.usesColor) {
                    Box(Modifier.size(14.dp).background(Color(rule.color), CircleShape))
                }
                Column {
                    Text(
                        if (rule.activity == PrivacyActivity.MICROPHONE)
                            stringResource(R.string.privacy_microphone_active)
                        else stringResource(R.string.privacy_camera_active),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Caption(
                        if (rule.isCatchAll) stringResource(R.string.rules_any_app)
                        else rule.appLabel.ifBlank { rule.pkg }
                    )
                    Caption(
                        stringResource(
                            R.string.privacy_card_summary,
                            formatDuration(rule.lightMs),
                            formatDuration(rule.cooldownMs),
                        )
                    )
                }
            }
            val switchName = stringResource(
                R.string.common_rule_switch,
                if (rule.activity == PrivacyActivity.MICROPHONE)
                    stringResource(R.string.privacy_microphone_active)
                else stringResource(R.string.privacy_camera_active),
            )
            Switch(
                checked = rule.enabled,
                onCheckedChange = { onToggle() },
                modifier = Modifier.semantics { contentDescription = switchName },
            )
        }
        LedStrip(
            rule.pattern,
            rule.effectiveLook(),
            active = rule.enabled,
            heightDp = 34,
        )
        ButtonGroup { buttonModifier ->
            FilledTonalButton(onClick = onEdit, modifier = buttonModifier) {
                ButtonLabel(stringResource(R.string.common_edit))
            }
            TestButton(testing, onTest, buttonModifier)
            TextButton(onClick = onDelete, modifier = buttonModifier) {
                ButtonLabel(stringResource(R.string.common_delete))
            }
        }
    }
}

@Composable
fun PrivacyActivityPickerDialog(onDismiss: () -> Unit, onPick: (PrivacyActivity) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        title = { Text(stringResource(R.string.privacy_choose_activity)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PrivacyActivityChoice(
                    icon = { Icon(Icons.Rounded.Mic, contentDescription = null) },
                    title = stringResource(R.string.privacy_microphone_active),
                    body = stringResource(R.string.privacy_microphone_hint),
                    onClick = { onPick(PrivacyActivity.MICROPHONE) },
                )
                PrivacyActivityChoice(
                    icon = { Icon(Icons.Rounded.PhotoCamera, contentDescription = null) },
                    title = stringResource(R.string.privacy_camera_active),
                    body = stringResource(R.string.privacy_camera_hint),
                    onClick = { onPick(PrivacyActivity.CAMERA) },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { ButtonLabel(stringResource(R.string.common_cancel)) }
        },
    )
}

@Composable
private fun PrivacyActivityChoice(
    icon: @Composable () -> Unit,
    title: String,
    body: String,
    onClick: () -> Unit,
) {
    PixelCard(modifier = Modifier.padding(horizontal = 0.dp), tone = 1, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            icon()
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Caption(body)
            }
        }
    }
}

/*
 * The open camera/microphone editor and its unsaved changes survive the activity being recreated (a
 * font size or language change, which the manifest does not handle itself) and process death, as the
 * app rule editor's do. A privacy rule already serialises for storage, so the saved form is that JSON.
 */
internal fun encodePrivacyRule(rule: PrivacyRule): String = rule.toPrefsJson().toString()

/** Null, so the editor stays closed, for anything that is not a rule this app can read (never a crash). */
internal fun decodePrivacyRule(saved: String): PrivacyRule? =
    runCatching { PrivacyRule.fromJson(org.json.JSONObject(saved)) }.getOrNull()

/** For the editor's own draft. */
private val PrivacyRuleSaver = Saver<PrivacyRule, String>(save = { encodePrivacyRule(it) }, restore = ::decodePrivacyRule)

/** For "which rule is open in the editor", null when none is. */
internal val OpenPrivacyRuleSaver = Saver<PrivacyRule?, String>(
    save = { it?.let(::encodePrivacyRule) },
    restore = ::decodePrivacyRule,
)

@Composable
fun PrivacyRuleEditorDialog(
    rule: PrivacyRule,
    existing: List<PrivacyRule>,
    testing: Boolean,
    onDismiss: () -> Unit,
    onSave: (PrivacyRule) -> Unit,
    onTest: (PrivacyRule) -> Unit,
) {
    var edited by rememberSaveable(rule, stateSaver = PrivacyRuleSaver) { mutableStateOf(rule) }
    val replacesAnother = existing.any { it.id == edited.id && it != rule }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = EDITOR_DIALOG,
        shape = MaterialTheme.shapes.extraLarge,
        title = {
            Text(
                if (edited.isCatchAll) stringResource(R.string.rules_any_app)
                else edited.appLabel.ifBlank { edited.pkg }
            )
        },
        confirmButton = {
            Button(onClick = { onSave(edited) }) {
                ButtonLabel(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                ButtonLabel(stringResource(R.string.common_cancel))
            }
        },
        text = {
            RuleEditorForm(testing, onTest = { onTest(edited) }) {
                val microphone = stringResource(R.string.privacy_microphone)
                val camera = stringResource(R.string.privacy_camera)
                SegmentedSelector(
                    options = PrivacyActivity.entries,
                    selected = edited.activity,
                    label = { if (it == PrivacyActivity.MICROPHONE) microphone else camera },
                    onSelect = { edited = edited.withActivity(it) },
                )
                Caption(stringResource(R.string.privacy_observation_note))

                Unfold(
                    open = edited.pattern.usesColor,
                    gap = 14.dp,
                    control = {
                        PatternCarousel(
                            selected = edited.pattern,
                            options = PrivacyRule.selectablePatterns,
                            onSelect = { edited = edited.copy(pattern = it) },
                        )
                    },
                ) {
                    val gradient = edited.pattern == Pattern.GRADIENT
                    Unfold(
                        open = gradient,
                        gap = 14.dp,
                        control = {
                            ColorPicker(
                                edited.color,
                                { edited = edited.copy(color = it) },
                                stringResource(if (gradient) R.string.style_gradient_start else R.string.widget_colour),
                            )
                        },
                    ) {
                        ColorPicker(
                            edited.secondColor,
                            { edited = edited.copy(secondColor = it) },
                            stringResource(R.string.style_gradient_end),
                        )
                    }
                }

                GatedDurationSlider(
                    label = stringResource(R.string.privacy_light_time),
                    valueMs = edited.lightMs,
                    minMs = PrivacyRule.MIN_PHASE_MS,
                    safeMaxMs = Limits.WARN_ABOVE_MS,
                    extendedMaxMs = PrivacyRule.MAX_PHASE_MS,
                    unlockLabel = stringResource(R.string.privacy_allow_long_light),
                    warnFirst = stringResource(R.string.privacy_long_warn_first_title) to
                        stringResource(R.string.privacy_long_warn_first_body),
                    warnSecond = stringResource(R.string.privacy_long_warn_second_title) to
                        stringResource(R.string.privacy_long_warn_second_body),
                    onChange = { edited = edited.copy(lightMs = it) },
                )

                PixelSlider(
                    label = stringResource(R.string.privacy_cooldown),
                    value = edited.cooldownMs.toFloat(),
                    range = PrivacyRule.MIN_PHASE_MS.toFloat()..PrivacyRule.MAX_PHASE_MS.toFloat(),
                    onChange = { edited = edited.copy(cooldownMs = it.toInt()) },
                    typeInSeconds = true,
                ) { formatDuration(it.toInt()) }
                Caption(
                    if (edited.cooldownMs < 10_000)
                        stringResource(R.string.privacy_cooldown_short_warning)
                    else stringResource(R.string.privacy_cooldown_recommendation)
                )

                if (edited.pattern.usesSpeed) {
                    PixelSlider(
                        stringResource(R.string.rules_time_per_cycle),
                        edited.speedMs.toFloat(), 150f..5000f,
                        { edited = edited.copy(speedMs = it.toInt()) },
                        typeInSeconds = true,
                    ) { formatDuration(it.toInt()) }
                }
                PixelSlider(
                    stringResource(R.string.rules_brightness),
                    edited.brightness, 0.05f..1f,
                    { edited = edited.copy(brightness = it) },
                ) { stringResource(R.string.common_percent, (it * 100).toInt()) }

                Caption(stringResource(R.string.privacy_one_minute_cap))
                if (replacesAnother) Caption(stringResource(R.string.privacy_replace_warning))
            }
        },
    )
}
