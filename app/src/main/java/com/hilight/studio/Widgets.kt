package com.hilight.studio

import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp

val PRESET_COLORS = listOf(
    0xFFFF1744, 0xFFFF6D00, 0xFFFFD600, 0xFF00E676, 0xFF00E5FF,
    0xFF2979FF, 0xFF7C4DFF, 0xFFFF4081, 0xFFFFFFFF, 0xFFFF80AB,
).map { it.toInt() }

private val PRESET_COLOR_NAMES = PRESET_COLORS.zip(
    listOf(
        R.string.colour_red, R.string.colour_orange, R.string.colour_yellow, R.string.colour_green,
        R.string.colour_cyan, R.string.colour_blue, R.string.colour_purple, R.string.colour_pink,
        R.string.colour_white, R.string.colour_light_pink,
    )
).toMap()

/** What TalkBack calls a colour: the name of one of the ten, or "Custom colour". */
@StringRes
internal fun colourNameRes(argb: Int): Int = PRESET_COLOR_NAMES[argb] ?: R.string.colour_custom

internal class PreviewLauncher(
    /** Why the preview can't light, as the message to show, or null when it can. */
    private val blockedReason: () -> String?,
    private val tell: (String) -> Unit,
    private val store: Store,
) {
    /** False when the preview was blocked; the user has been told why. */
    operator fun invoke(
        pattern: Pattern, color: Int, speedMs: Int, brightness: Float, durationMs: Int,
    ): Boolean = launch { store.preview(pattern, color, speedMs, brightness, durationMs) }

    /** Plays a whole [look]. [key] names what started it, for a button that can stop it again. */
    operator fun invoke(look: Ambient, durationMs: Int, key: String): Boolean =
        launch { store.previewLook(look, durationMs, key) }

    private fun launch(play: () -> Unit): Boolean {
        val reason = blockedReason()
        if (reason == null) play() else tell(reason)
        return reason == null
    }
}

/** Launches every in-app preview through one truthful guard check without adding UI controls. */
@Composable
internal fun rememberPreviewLauncher(store: Store): PreviewLauncher {
    val context = LocalContext.current.applicationContext
    val resources = LocalResources.current
    return remember(store, context, resources) {
        PreviewLauncher(
            blockedReason = {
                if (!store.isRendererConnectedForUi(store.status.value)) {
                    resources.getString(R.string.test_not_connected)
                } else {
                    store.previewSuppressionReason()?.let {
                        resources.getString(R.string.test_blocked_by_guard, resources.getString(it.shortRes))
                    }
                }
            },
            tell = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() },
            store = store,
        )
    }
}

/**
 * Ten swatches and a custom one, plus hue / saturation / intensity.
 *
 * The selected swatch grows on a spring and keeps a ring, the way Pixel's wallpaper and theme
 * pickers behave, and the hue track is the gradient itself rather than a tinted bar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ColorPicker(
    color: Int,
    onColor: (Int) -> Unit,
    // Callers editing a named colour pass their own heading, so this stays a String. The default is
    // read from resources, which a composable default expression is allowed to do.
    label: String = stringResource(R.string.widget_colour),
) {
    // Hue, saturation and value are held here, not re-derived from the 8-bit colour each time:
    // at saturation 0 or full white that colour has no hue left, so the hue jumped to red (C-18).
    val held = remember { HeldHsv(color) }
    val hsv = held.sync(color)
    val emit: (Float, Float, Float) -> Unit = { h, s, v -> onColor(held.set(h, s, v)) }
    val emitHue: (Float) -> Unit = { h -> emit(h, saturationForHue(color, hsv[1]), hsv[2]) }
    val hueDrag = rememberSliderDrag()
    val hueInteraction = remember { MutableInteractionSource() }
    var choosingCustom by remember { mutableStateOf(false) }
    val hueName = stringResource(R.string.widget_hue)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f).padding(end = 12.dp),
            )
            Box(
                Modifier
                    .size(30.dp)
                    .background(Color(color), CircleShape)
                    .border(2.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
            )
        }

        ColourSwatches(color, onColor, onCustom = { choosingCustom = true })

        // hue: the track is the spectrum, the thumb rides on top
        Box(
            Modifier
                .fillMaxWidth()
                .height(46.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(22.dp)
                    .padding(horizontal = 6.dp)
                    .background(
                        Brush.horizontalGradient(HUES),
                        CircleShape,
                    )
            )
            val shownHue = hueDrag.shown(hsv[0])
            val hueColors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.Transparent,
                inactiveTrackColor = Color.Transparent,
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent,
            )
            Slider(
                value = shownHue,
                valueRange = 0f..359f,
                onValueChange = { h -> hueDrag.change(h, emitHue) },
                onValueChangeFinished = { hueDrag.finish(emitHue) },
                modifier = Modifier.semantics {
                    contentDescription = hueName
                    stateDescription = "${shownHue.toInt()}\u00B0"
                },
                interactionSource = hueInteraction,
                colors = hueColors,
                // Outlined, so the white thumb still shows past the ends of the bar in light mode.
                thumb = {
                    SliderDefaults.Thumb(
                        interactionSource = hueInteraction,
                        modifier = Modifier.border(2.dp, THUMB_OUTLINE, CircleShape),
                        colors = hueColors,
                        thumbSize = DpSize(8.dp, 44.dp),
                    )
                },
            )
        }

        PixelSlider(stringResource(R.string.widget_saturation), hsv[1], 0f..1f, { s ->
            emit(hsv[0], s, hsv[2])
        }) { stringResource(R.string.widget_percent, (it * 100).toInt()) }
        PixelSlider(stringResource(R.string.widget_intensity), hsv[2], 0.05f..1f, { v ->
            emit(hsv[0], hsv[1], v)
        }) { stringResource(R.string.widget_percent, (it * 100).toInt()) }
    }

    if (choosingCustom) {
        ColourBoxDialog(
            hue = hsv[0],
            saturation = hsv[1],
            preview = { h, s -> Color.hsv(h, s, hsv[2]) },
            onDismiss = { choosingCustom = false },
            onChosen = { h, s ->
                emit(h, s, hsv[2])
                choosingCustom = false
            },
        )
    }
}

/** Dark enough to edge a white thumb on any colour, in light and dark mode alike. */
private val THUMB_OUTLINE = Color.Black.copy(alpha = 0.8f)

/**
 * The saturation a hue change should use. White and grey have no colour for a hue to turn, so the
 * bar seemed dead on them; there it jumps to the full colour.
 */
internal fun saturationForHue(color: Int, saturation: Float): Float {
    val blue = color and 0xFF
    val grey = (color shr 16 and 0xFF) == blue && (color shr 8 and 0xFF) == blue
    return if (grey) 1f else saturation
}

/** The ten colours in two rows of five, and the custom one beside them, or below where it is narrow. */
@Composable
private fun ColourSwatches(color: Int, onColor: (Int) -> Unit, onCustom: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        val customFits = maxWidth >= SWATCH_TARGET * 6
        val custom: @Composable (Modifier) -> Unit = { modifier ->
            val selected = color !in PRESET_COLORS
            ColourSwatch(R.string.colour_custom, selected, onCustom, modifier, Brush.sweepGradient(HUES)) {
                if (selected) {
                    Box(
                        Modifier
                            .size(20.dp)
                            .background(Color(color), CircleShape)
                            .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)
                    )
                }
            }
        }
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(5f)) {
                    PRESET_COLORS.chunked(5).forEach { row ->
                        Row {
                            row.forEach { c ->
                                ColourSwatch(
                                    colourNameRes(c), c == color, { onColor(c) }, Modifier.weight(1f),
                                    SolidColor(Color(c)),
                                )
                            }
                        }
                    }
                }
                if (customFits) custom(Modifier.weight(1f))
            }
            if (!customFits) custom(Modifier.fillMaxWidth(1 / 5f))
        }
    }
}

private val SWATCH_TARGET = 48.dp

/** Every hue once around, red to red. */
private val HUES = (0..6).map { Color(Renderer.hsv(it * 60f)) }

/** A 48 dp radio target around a 34 dp circle (C-19). */
@Composable
private fun ColourSwatch(
    @StringRes nameRes: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    fill: Brush,
    centre: @Composable () -> Unit = {},
) {
    val haptics = LocalHapticFeedback.current
    val name = stringResource(nameRes)
    val scale by animateFloatAsState(
        if (selected) 1.16f else 1f,
        spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMedium),
        label = "swatch",
    )
    Box(
        modifier
            .height(SWATCH_TARGET)
            .selectable(selected = selected, role = Role.RadioButton) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            }
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .scale(scale)
                .size(34.dp)
                .background(fill, CircleShape)
                .border(
                    if (selected) 3.dp else 1.dp,
                    if (selected) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) { centre() }
    }
}

/**
 * The colour box: drag to any hue (across) and saturation (up). It has no brightness, because
 * brightness has its own slider; [preview] shows the colour as it will be saved.
 */
@Composable
private fun ColourBoxDialog(
    hue: Float,
    saturation: Float,
    preview: (Float, Float) -> Color,
    onDismiss: () -> Unit,
    onChosen: (Float, Float) -> Unit,
) {
    var picked by remember { mutableStateOf(hue to saturation) }
    val (h, s) = picked
    val boxName = stringResource(R.string.widget_hue) + ", " + stringResource(R.string.widget_saturation)
    val boxValue = "${h.toInt()}\u00B0, " + stringResource(R.string.widget_percent, (s * 100).toInt())
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.colour_custom), Modifier.weight(1f).padding(end = 12.dp))
                Box(
                    Modifier
                        .size(44.dp)
                        .background(preview(h, s), CircleShape)
                        .border(2.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                )
            }
        },
        text = {
            Box(
                Modifier
                    .aspectRatio(1f)
                    .semantics {
                        contentDescription = boxName
                        stateDescription = boxValue
                    }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val pick = { at: Offset ->
                                picked = colourBoxPick(at.x, at.y, size.width.toFloat(), size.height.toFloat())
                            }
                            val down = awaitFirstDown()
                            down.consume()
                            pick(down.position)
                            drag(down.id) { change ->
                                change.consume()
                                pick(change.position)
                            }
                        }
                    }
                    .drawBehind {
                        val corner = CornerRadius(16.dp.toPx())
                        drawRoundRect(Brush.horizontalGradient(HUES), cornerRadius = corner)
                        drawRoundRect(
                            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0f), Color.White)),
                            cornerRadius = corner,
                        )
                        // Kept whole inside the square, so the ring never leaves it at an edge.
                        val radius = 13.dp.toPx()
                        val at = Offset(
                            (h / 360f * size.width).coerceIn(radius, size.width - radius),
                            ((1f - s) * size.height).coerceIn(radius, size.height - radius),
                        )
                        drawCircle(Color.hsv(h, s, 1f), radius, at)
                        drawCircle(THUMB_OUTLINE, radius, at, style = Stroke(5.dp.toPx()))
                        drawCircle(Color.White, radius, at, style = Stroke(2.dp.toPx()))
                    }
            )
        },
        confirmButton = {
            TextButton(onClick = {
                // Untouched, the colour stays exactly as it was, with no rounding.
                if (picked == (hue to saturation)) onDismiss() else onChosen(h, s)
            }) { ButtonLabel(stringResource(R.string.common_ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { ButtonLabel(stringResource(R.string.common_cancel)) }
        },
    )
}

/** Hue (0 to 359) and saturation (1 at the top) under a point of the colour box, held inside it. */
internal fun colourBoxPick(x: Float, y: Float, width: Float, height: Float): Pair<Float, Float> =
    (x / width * 360f).coerceIn(0f, 359f) to (1f - y / height).coerceIn(0f, 1f)

/**
 * The picker's HSV, kept across recompositions. A colour that came back from our own [set] keeps
 * the held values; a colour from outside (a swatch, a preset) re-seeds them, keeping the old hue
 * when the new colour has none (grey, white or black).
 */
internal class HeldHsv(color: Int) {
    private var hsv = toHsv(color)
    private var lastColor = color

    fun sync(color: Int): FloatArray {
        if (color != lastColor) {
            val fresh = toHsv(color)
            hsv = if (fresh[1] == 0f || fresh[2] == 0f) floatArrayOf(hsv[0], fresh[1], fresh[2]) else fresh
            lastColor = color
        }
        return hsv
    }

    fun set(h: Float, s: Float, v: Float): Int {
        hsv = floatArrayOf(h, s, v)
        lastColor = android.graphics.Color.HSVToColor(hsv)
        return lastColor
    }

    private companion object {
        fun toHsv(color: Int) = FloatArray(3).also { android.graphics.Color.colorToHSV(color, it) }
    }
}

/**
 * Eight LED colours from the wallpaper's own Material You scheme, whether or not the app's colours
 * follow it.
 */
fun wallpaperLedColours(context: Context, dark: Boolean): List<Int> {
    val scheme = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    return wallpaperLedColoursFrom(
        listOf(scheme.primary, scheme.secondary, scheme.tertiary)
            .map { android.graphics.Color.valueOf(it.red, it.green, it.blue).toArgb() },
    )
}

/**
 * Walks between the [seeds]' colours so all eight LEDs differ but stay in the wallpaper's family.
 *
 * Saturation and value are pushed up, because scheme tones are pale by design and pale is nearly
 * invisible on an LED. A seed that is close to grey has no hue worth keeping, though: its hue
 * reads as 0, and pushing that to full saturation turned a monochrome theme into eight red LEDs
 * (FAIL-11). Such a seed stays neutral, white at full value, and a walk between a neutral and a
 * coloured seed fades between the two.
 */
internal fun wallpaperLedColoursFrom(seeds: List<Int>): List<Int> {
    val colours = seeds.ifEmpty { listOf(0xFFFFFFFF.toInt()) }
    fun saturationOf(c: Int): Float {
        val max = maxOf(c shr 16 and 0xFF, c shr 8 and 0xFF, c and 0xFF)
        val min = minOf(c shr 16 and 0xFF, c shr 8 and 0xFF, c and 0xFF)
        return if (max == 0) 0f else (max - min).toFloat() / max
    }
    // A colourful scheme's own secondary is pale in the dark theme (#CCC2DC: 0.118) but still has
    // its hue, so the higher bar applies only when no seed clears it: a grey theme.
    val greyTheme = colours.all { saturationOf(it) < GREY_THEME_SATURATION }
    val keys = colours.map { seed ->
        val r = (seed shr 16 and 0xFF) / 255f
        val g = (seed shr 8 and 0xFF) / 255f
        val b = (seed and 0xFF) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val hue = when {
            max == min -> 0f
            max == r -> 60f * (((g - b) / (max - min)) % 6f)
            max == g -> 60f * ((b - r) / (max - min) + 2f)
            else -> 60f * ((r - g) / (max - min) + 4f)
        }.let { if (it < 0f) it + 360f else it }
        // Grey in, white out: only a seed with real colour keeps its hue at full saturation.
        hue to if (greyTheme || saturationOf(seed) < NEUTRAL_SATURATION) 0f else 1f
    }
    return (0 until LED_COUNT).map { i ->
        val t = i.toFloat() / LED_COUNT * keys.size
        val (hueA, satA) = keys[t.toInt().coerceAtMost(keys.lastIndex)]
        val (hueB, satB) = keys[(t.toInt() + 1).coerceAtMost(keys.lastIndex)]
        val f = t - t.toInt()
        // A neutral end has no hue of its own, so the walk keeps the coloured end's.
        val fromHue = if (satA == 0f) hueB else hueA
        val toHue = if (satB == 0f) hueA else hueB
        Renderer.hsv(fromHue + (toHue - fromHue) * f, satA + (satB - satA) * f, 1f)
    }
}

/** A scheme whose seeds are all below this is a grey theme. */
private const val GREY_THEME_SATURATION = 0.12f

/**
 * Below this a single seed has no hue worth keeping, whatever the others are: a near-grey accent
 * (#C8BFBF, 0.045) stays white, the palest real secondary (#CCC2DC, 0.118) keeps its colour.
 */
private const val NEUTRAL_SATURATION = 0.08f
