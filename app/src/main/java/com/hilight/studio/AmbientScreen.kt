package com.hilight.studio

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import android.widget.Toast
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** The main style: pattern, colours, timing. */
@Composable
fun AmbientScreen(store: Store) {
    val ambient by store.ambient.collectAsStateWithLifecycle()
    val enabled by store.enabled.collectAsStateWithLifecycle()
    val autoOffMs by store.ambientTimeoutMs.collectAsStateWithLifecycle()
    val supportPrompt = rememberSupportPromptState()
    var editingLed by rememberSaveable { mutableIntStateOf(0) }

    PresetsCard(store)
    supportPrompt.Content(showCard = false)

    PixelCard(tone = 2) {
        SectionTitle(
            stringResource(R.string.style_main_style),
            trailing = { Caption(stringResource(R.string.style_auto_off, formatDuration(autoOffMs))) },
        )
        LedStrip(ambient.pattern, ambient, active = enabled, heightDp = 46)
        Unfold(
            open = !enabled,
            control = {
                PatternCarousel(
                    selected = ambient.pattern,
                    options = Pattern.entries,
                    onSelect = { pattern ->
                        supportPrompt.onPatternSelected(pattern) {
                            store.setAmbient(ambient.copy(pattern = pattern))
                        }
                    },
                )
            },
        ) {
            CaptionAction(
                text = stringResource(R.string.style_control_off_warning),
                button = stringResource(R.string.style_turn_on),
                textColor = MaterialTheme.colorScheme.error,
                onClick = { store.setEnabled(true) },
            )
        }
    }

    // options morph rather than jump when the pattern changes
    Swap(ambient.pattern, clip = true) { pattern ->
        Column {
            when (pattern) {
                Pattern.RANDOM -> PixelCard {
                    SectionTitle(stringResource(R.string.pattern_random))
                    PixelSlider(
                        stringResource(R.string.style_change_every),
                        ambient.randomIntervalMs.toFloat(),
                        150f..8000f,
                        { store.setAmbient(ambient.copy(randomIntervalMs = it.toInt())) },
                        typeInSeconds = true,
                    ) {
                        // shown to a tenth of a second, so dragging does not spray digits
                        val tenths = (it / 100).toInt() / 10f
                        stringResource(R.string.duration_seconds_fraction, tenths.toString())
                    }
                    ToggleRow(stringResource(R.string.style_colour_per_led), ambient.randomPerLed) {
                        store.setAmbient(ambient.copy(randomPerLed = it))
                    }
                    ToggleRow(stringResource(R.string.style_fade_between_colours), ambient.randomSmooth) {
                        store.setAmbient(ambient.copy(randomSmooth = it))
                    }
                    PixelSlider(
                        stringResource(R.string.style_saturation),
                        ambient.randomSaturation,
                        0.2f..1f,
                        { store.setAmbient(ambient.copy(randomSaturation = it)) },
                    ) { stringResource(R.string.style_percent, (it * 100).toInt()) }
                }

                Pattern.RAINBOW -> PixelCard {
                    SectionTitle(stringResource(R.string.pattern_rainbow))
                    ToggleRow(stringResource(R.string.style_rainbow_spread), ambient.rainbowSpread) {
                        store.setAmbient(ambient.copy(rainbowSpread = it))
                    }
                }

                Pattern.CUSTOM -> PixelCard {
                    SectionTitle(stringResource(R.string.style_per_led_colours))
                    Caption(stringResource(R.string.style_per_led_hint))
                    // Two rows of four: eight 48 dp targets don't fit one row.
                    Column(Modifier.selectableGroup()) {
                        ambient.perLed.chunked(4).forEachIndexed { row, colours ->
                            Row(Modifier.fillMaxWidth()) {
                                colours.forEachIndexed { column, c ->
                                    val i = row * 4 + column
                                    LedSwatch(
                                        color = c,
                                        selected = i == editingLed,
                                        name = stringResource(R.string.style_led_number, i + 1),
                                        modifier = Modifier.weight(1f),
                                    ) { editingLed = i }
                                }
                            }
                        }
                    }
                    ColorPicker(
                        color = ambient.perLed[editingLed],
                        onColor = { c ->
                            store.setAmbient(
                                ambient.copy(
                                    perLed = ambient.perLed.toMutableList().also { it[editingLed] = c })
                            )
                        },
                        label = stringResource(R.string.style_led_number, editingLed + 1),
                    )
                    // The renderer rotates only above 50 ms, so 50 itself is off (N-22).
                    val rotating = ambient.rotateMs > Renderer.ROTATE_MIN_MS
                    Unfold(
                        open = rotating,
                        control = {
                            ToggleRow(stringResource(R.string.style_rotate_colours), rotating) {
                                store.setAmbient(ambient.copy(rotateMs = if (it) Renderer.ROTATE_DEFAULT_MS else 0))
                            }
                        },
                    ) {
                        // Switching off sets 0; the slider folds away with the time it had.
                        var stepMs by remember { mutableIntStateOf(ambient.rotateMs) }
                        if (rotating) stepMs = ambient.rotateMs
                        PixelSlider(
                            stringResource(R.string.style_time_per_step),
                            stepMs.toFloat(),
                            100f..2000f,
                            { store.setAmbient(ambient.copy(rotateMs = Renderer.rotateMsFromSlider(it))) },
                        ) { stringResource(R.string.duration_seconds_fraction, "%.1f".format(it / 1000f)) }
                    }
                    FillAllButtons(store, selectedColour = ambient.perLed[editingLed])
                }

                Pattern.GRADIENT -> PixelCard {
                    SectionTitle(stringResource(R.string.pattern_gradient))
                    ColorPicker(
                        ambient.color,
                        { store.setAmbient(ambient.copy(color = it)) },
                        stringResource(R.string.style_gradient_start),
                    )
                    ColorPicker(
                        ambient.secondColor,
                        { store.setAmbient(ambient.copy(secondColor = it)) },
                        stringResource(R.string.style_gradient_end),
                    )
                }

                Pattern.OFF -> PixelCard {
                    SectionTitle(stringResource(R.string.pattern_off))
                    Caption(stringResource(R.string.style_off_body))
                }

                else -> PixelCard {
                    SectionTitle(stringResource(pattern.labelRes))
                    ColorPicker(ambient.color, { store.setAmbient(ambient.copy(color = it)) })
                }
            }

            if (pattern != Pattern.OFF) {
                PixelCard {
                    SectionTitle(stringResource(R.string.style_timing))
                    if (pattern.usesSpeed) {
                        PixelSlider(
                            stringResource(R.string.style_time_per_cycle),
                            ambient.speedMs.toFloat(),
                            150f..8000f,
                            { store.setAmbient(ambient.copy(speedMs = it.toInt())) },
                            typeInSeconds = true,
                        ) { formatDuration(it.toInt()) }
                        pattern.cycleMeaningRes?.let { Caption(stringResource(it)) }
                    }
                    PixelSlider(
                        stringResource(R.string.style_brightness),
                        ambient.brightness,
                        Ambient.MIN_BRIGHTNESS..1f,
                        { store.setAmbient(ambient.copy(brightness = it)) },
                    ) { stringResource(R.string.style_percent, (it * 100).toInt()) }
                }
            }
        }
    }
}

/** The three buttons that replace all eight colours at once, each with an Undo. */
@Composable
private fun FillAllButtons(store: Store, selectedColour: Int) {
    val ctx = LocalContext.current
    val dark = isSystemInDarkTheme()
    val showUndo = rememberUndoBar()
    val filled = stringResource(R.string.style_fill_done)
    val fill: (List<Int>) -> Unit = { colours ->
        val before = store.ambient.value.perLed
        store.setAmbient(store.ambient.value.copy(perLed = colours))
        // A second tap changes nothing, and must not replace the way back to the user's own colours.
        if (colours != before) {
            showUndo(filled) { store.setAmbient(store.ambient.value.copy(perLed = before)) }
        }
    }
    // Narrow padding, so the three labels fit beside each other.
    val padding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
    Caption(stringResource(R.string.style_fill_all))
    ButtonGroup { buttonModifier ->
        FilledTonalButton(
            onClick = { fill(List(LED_COUNT) { i -> Renderer.hsv(i * 360f / LED_COUNT) }) },
            contentPadding = padding,
            modifier = buttonModifier,
        ) { ButtonLabel(stringResource(Pattern.RAINBOW.shortLabelRes)) }
        FilledTonalButton(
            onClick = { fill(wallpaperLedColours(ctx, dark)) },
            contentPadding = padding,
            modifier = buttonModifier,
        ) { ButtonLabel(stringResource(R.string.style_wallpaper)) }
        FilledTonalButton(
            onClick = { fill(List(LED_COUNT) { selectedColour }) },
            contentPadding = padding,
            modifier = buttonModifier,
        ) { ButtonLabel(stringResource(R.string.style_this_colour)) }
    }
}

/**
 * Text typed or pasted into Style's dialogs is kept across recreation only while it is small. Saved
 * state goes through Android's binder transaction (about 1 MB for the whole activity), so a very large
 * paste saved as it is would crash the app with TransactionTooLargeException when it goes to the
 * background. An export of every preset is a few KB; a larger text stays in memory while the app runs.
 */
internal const val MAX_SAVED_TEXT_CHARS = 16_384
internal val BoundedTextSaver = Saver<String, String>(
    save = { if (it.length <= MAX_SAVED_TEXT_CHARS) it else "" },
    restore = { it },
)

/** Saved looks: apply with a tap, save the current one, and move them between devices as JSON. */
@Composable
private fun PresetsCard(store: Store) {
    val ctx = LocalContext.current
    val presets by store.presets.collectAsStateWithLifecycle()
    val ambient by store.ambient.collectAsStateWithLifecycle()
    val showUndo = rememberUndoBar()
    // Saved, so a half-typed name or pasted presets survive a font size or language change and the
    // process being killed in the background, like the rule editors' drafts.
    var naming by rememberSaveable { mutableStateOf(false) }
    var importing by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable(stateSaver = BoundedTextSaver) { mutableStateOf("") }
    var importText by rememberSaveable(stateSaver = BoundedTextSaver) { mutableStateOf("") }
    val chips = rememberLazyListState()
    // A look that was just saved is shown, wherever in the row it landed.
    var savedName by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(savedName, presets) {
        val saved = savedName ?: return@LaunchedEffect
        // Not yet the list with the saved look in its place; this runs again when it is.
        if (presets != store.presets.value) return@LaunchedEffect
        try {
            chips.showItem(presets.indexOfLast { it.name == saved })
        } finally {
            if (savedName == saved) savedName = null
        }
    }

    PixelCard {
        SectionTitle(
            stringResource(R.string.style_presets),
            trailing = {
                CountCaption(presets.size) { stringResource(R.string.style_presets_saved, it) }
            },
        )
        Swap(presets.isEmpty(), clip = true) { none ->
            if (none) Caption(stringResource(R.string.style_presets_empty), Modifier.fillMaxWidth())
            else LazyRow(
                state = chips,
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val usedKeys = HashSet<String>()
                presets.forEach { preset ->
                    item(key = usedKeys.addUnique(preset.name)) {
                        // Apply and delete are separate 48 dp targets, and delete has a name and an
                        // Undo, so a near miss on the chip no longer loses a saved look (C-13).
                        val deleteLabel = stringResource(R.string.style_preset_delete, preset.name)
                        val deletedMessage = stringResource(R.string.style_preset_deleted, preset.name)
                        val appliedMessage = stringResource(R.string.style_preset_applied, preset.name)
                        val inUse = preset.ambient == ambient
                        val bg = animateColorAsState(
                            if (inUse) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceContainerHighest,
                            tween(Motion.COLOUR_MS),
                            label = "presetBg",
                        )
                        val fg = animateColorAsState(
                            if (inUse) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurface,
                            tween(Motion.COLOUR_MS),
                            label = "presetFg",
                        )
                        val icon = animateColorAsState(
                            if (inUse) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            tween(Motion.COLOUR_MS),
                            label = "presetIcon",
                        )
                        Row(
                            listMotion().clip(CircleShape).drawBehind { drawRect(bg.value) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .heightIn(min = 48.dp)
                                    .selectable(selected = inUse, role = Role.RadioButton) {
                                        val before = store.ambient.value
                                        store.applyPreset(preset)
                                        // Tapping the preset in use only lights it again, and must not
                                        // replace the way back to the look before it.
                                        if (before != preset.ambient) {
                                            showUndo(appliedMessage) { store.setAmbient(before) }
                                        }
                                    }
                                    .padding(start = 16.dp, end = 4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                BasicText(
                                    preset.name,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = { fg.value },
                                )
                            }
                            IconButton(onClick = {
                                val index = store.deletePreset(preset)
                                showUndo(deletedMessage) {
                                    store.restorePreset(preset, index)
                                }
                            }) {
                                Icon(
                                    rememberVectorPainter(Icons.Rounded.Close),
                                    tint = { icon.value },
                                    contentDescription = deleteLabel,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        ButtonGroup { buttonModifier ->
            FilledTonalButton(
                onClick = { name = ""; naming = true },
                modifier = buttonModifier,
            ) { ButtonLabel(stringResource(R.string.common_save)) }
            FilledTonalButton(
                onClick = { shareText(ctx, store.exportPresets()) },
                enabled = presets.isNotEmpty(),
                modifier = buttonModifier,
            ) { ButtonLabel(stringResource(R.string.style_export)) }
            FilledTonalButton(
                onClick = { importText = ""; importing = true },
                modifier = buttonModifier,
            ) { ButtonLabel(stringResource(R.string.style_import)) }
        }
    }

    if (naming) {
        // An empty field falls back to a numbered name. Resolved here rather than in the store,
        // because the store has no business holding a piece of copy in one language.
        val res = LocalResources.current
        val taken = presets.map { it.name }
        val fallbackName = nextFreePresetName(taken) { res.getString(R.string.style_preset_default_name, it) }
        AlertDialog(
            onDismissRequest = { naming = false },
            shape = MaterialTheme.shapes.extraLarge,
            title = { Text(stringResource(R.string.style_name_this_look)) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.style_name_field)) },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val chosen = name.trim().ifEmpty { fallbackName }
                    store.savePreset(chosen)
                    savedName = chosen
                    naming = false
                }) {
                    ButtonLabel(
                        stringResource(
                            if (name.trim() in taken) R.string.style_preset_replace else R.string.common_save
                        )
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { naming = false }) {
                    ButtonLabel(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    if (importing) {
        AlertDialog(
            onDismissRequest = { importing = false },
            shape = MaterialTheme.shapes.extraLarge,
            title = { Text(stringResource(R.string.style_paste_exported_presets)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = importText,
                        onValueChange = { importText = it },
                        label = { Text(stringResource(R.string.style_import_json_field)) },
                        modifier = Modifier.heightIn(max = 220.dp),
                    )
                    FilledTonalButton(onClick = { clipboardText(ctx)?.let { importText = it } }) {
                        ButtonLabel(stringResource(R.string.style_paste))
                    }
                }
            },
            confirmButton = {
                val res = LocalResources.current
                TextButton(onClick = {
                    val added = store.importPresets(importText)
                    Toast.makeText(
                        ctx,
                        // Read through LocalResources rather than the context: a Context captured in
                        // composition is not invalidated when the configuration changes, so after a
                        // locale switch this toast would have been built from the previous language's
                        // resources.
                        if (added == null) res.getString(R.string.style_import_failed)
                        else res.getQuantityString(R.plurals.style_import_count, added, added),
                        Toast.LENGTH_SHORT,
                    ).show()
                    importing = false
                }) { ButtonLabel(stringResource(R.string.style_import)) }
            },
            dismissButton = {
                TextButton(onClick = { importing = false }) {
                    ButtonLabel(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

private fun clipboardText(ctx: android.content.Context): String? =
    ctx.getSystemService(android.content.ClipboardManager::class.java)
        ?.primaryClip?.getItemAt(0)?.text?.toString()

private fun shareText(ctx: android.content.Context, text: String) {
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(android.content.Intent.EXTRA_TEXT, text)
    }
    ctx.startActivity(
        android.content.Intent.createChooser(send, ctx.getString(R.string.style_export_chooser))
    )
}

/** Scrolling pattern picker whose selection animates in colour and size. */
@Composable
fun PatternCarousel(
    selected: Pattern,
    options: List<Pattern>,
    onSelect: (Pattern) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val listState = rememberLazyListState()

    // keep the current pattern on screen, including when it is restored from settings
    LaunchedEffect(selected, options) {
        val index = options.indexOf(selected)
        if (index >= 0) listState.animateScrollToItem(index, scrollOffset = -120)
    }

    LazyRow(
        state = listState,
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(options, key = { it.key }) { p ->
            val isSelected = p == selected
            val bg = animateColorAsState(
                if (isSelected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceContainerHighest,
                tween(Motion.COLOUR_MS),
                label = "chipBg",
            )
            val fg = animateColorAsState(
                if (isSelected) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                tween(Motion.COLOUR_MS),
                label = "chipFg",
            )
            val scale = animateFloatAsState(if (isSelected) 1.04f else 1f, Motion.touch, label = "chipScale")
            // A 48 dp radio target; the chip keeps its look (C-19).
            Box(
                Modifier
                    .minimumInteractiveComponentSize()
                    .scaledBy(scale)
                    .clip(CircleShape)
                    .drawBehind { drawRect(bg.value) }
                    .selectable(selected = isSelected, role = Role.RadioButton) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onSelect(p)
                    }
                    .padding(horizontal = 18.dp, vertical = 11.dp),
            ) {
                BasicText(
                    stringResource(p.labelRes),
                    style = MaterialTheme.typography.labelLarge,
                    color = { fg.value },
                )
            }
        }
    }
}

@Composable
private fun LedSwatch(
    color: Int,
    selected: Boolean,
    name: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val scale = animateFloatAsState(if (selected) 1.1f else 1f, Motion.touch, label = "ledSwatch")
    // A 48 dp radio target named "LED 3", around the visible circle (C-19).
    Box(
        modifier
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            }
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(40.dp)
                .scaledBy(scale)
                .background(Color(color), CircleShape)
                .border(
                    if (selected) 3.dp else 1.dp,
                    if (selected) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    CircleShape,
                )
        )
    }
}
