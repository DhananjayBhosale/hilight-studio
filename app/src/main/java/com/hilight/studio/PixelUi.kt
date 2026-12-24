package com.hilight.studio

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.repeatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.RepeatMode
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.ripple
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * The Pixel-flavoured building blocks: tonal cards, springy presses, pill selectors and the little
 * animated status affordances the system UI uses.
 */

/** Pixel's system surfaces squash slightly when touched, on a spring rather than a curve. */
@Composable
private fun Modifier.pressSquash(pressed: Boolean, min: Float = 0.965f): Modifier {
    val scale = animateFloatAsState(if (pressed) min else 1f, Motion.touch, label = "press")
    return scaledBy(scale)
}

@Composable
fun PixelCard(
    modifier: Modifier = Modifier,
    tone: Int = 1,
    shape: Shape = MaterialTheme.shapes.large,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val color = when (tone) {
        0 -> MaterialTheme.colorScheme.surfaceContainerLow
        2 -> MaterialTheme.colorScheme.surfaceContainerHigh
        3 -> MaterialTheme.colorScheme.surfaceContainerHighest
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var base = modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 6.dp)
    if (onClick != null) {
        base = base
            .pressSquash(pressed)
            .clip(shape)
            .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick)
        Box(base.background(color)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                content()
            }
        }
        return
    }
    Box(base.background(color, shape)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            content()
        }
    }
}

@Composable
fun SectionTitle(text: String, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, fill = false))
        trailing?.invoke()
    }
}

@Composable
fun Caption(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = color,
        modifier = modifier,
    )
}

/**
 * A caption with its one action at the right end of the same row, so the action adds no line of its
 * own and the card keeps the height of a two-line caption. At a large font size the button goes
 * below, where neither is squeezed.
 */
@Composable
fun CaptionAction(
    text: String,
    button: String,
    tonal: Boolean = true,
    textColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit,
) {
    val action: @Composable () -> Unit = { SmallButton(button, tonal, onClick = onClick) }
    if (largeFont()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Caption(text, color = textColor)
            action()
        }
    } else {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Caption(text, Modifier.weight(1f), textColor)
            action()
        }
    }
}

/** A button that shares a row with other content without making the row taller. */
@Composable
fun SmallButton(text: String, tonal: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    // Drawn 32 dp high without the usual 48 dp layout box; Compose still extends the touch area of a
    // small clickable to 48 dp.
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Button(
            onClick = onClick,
            modifier = modifier.heightIn(min = 32.dp),
            colors = if (tonal) ButtonDefaults.filledTonalButtonColors()
            else ButtonDefaults.buttonColors(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
        ) { ButtonLabel(text) }
    }
}

/** Status chip with a breathing dot, the way Pixel shows a live connection. */
@Composable
fun LivePill(
    text: String,
    ok: Boolean,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
) {
    val bg by animateColorAsState(
        if (ok) MaterialTheme.colorScheme.secondaryContainer
        else MaterialTheme.colorScheme.errorContainer,
        tween(Motion.COLOUR_MS),
        label = "pillBg",
    )
    val fg by animateColorAsState(
        if (ok) MaterialTheme.colorScheme.onSecondaryContainer
        else MaterialTheme.colorScheme.onErrorContainer,
        tween(Motion.COLOUR_MS),
        label = "pillFg",
    )
    Row(
        modifier
            .then(
                if (onClick == null) Modifier
                else Modifier
                    .clip(CircleShape)
                    .clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick)
            )
            .background(bg, CircleShape)
            .padding(start = 10.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        BreathingDot(fg, animate = ok, key = text)
        // The pill takes the width of its new state instead of jumping to it.
        SwapText(text) {
            Text(it, style = MaterialTheme.typography.labelLarge, color = fg)
        }
    }
}

/**
 * A status dot that breathes a few times when it turns on or its [key] changes, then rests at full
 * colour. It used to breathe for as long as it was shown, which kept every screen with a live pill
 * redrawing about 60 times a second while idle (FAIL-7, battery).
 */
@Composable
fun BreathingDot(color: Color, animate: Boolean, size: Int = 8, key: Any? = null) {
    if (!animate) {
        // No animation at all, so a static dot keeps no frame callback running.
        Box(Modifier.size(size.dp).background(color.copy(alpha = 0.5f), CircleShape))
        return
    }
    val alpha = remember { Animatable(1f) }
    LaunchedEffect(key) {
        alpha.snapTo(0.35f)
        // An odd count of half-breaths ends on full colour; then no frame callback remains.
        alpha.animateTo(1f, repeatable(DOT_HALF_BREATHS, tween(1100), RepeatMode.Reverse))
    }
    // Read alpha in the draw phase, so the breathing redraws without recomposing.
    Box(
        Modifier
            .size(size.dp)
            .drawBehind { drawCircle(color.copy(alpha = alpha.value)) }
    )
}

/** Two and a half breaths, about 5.5 s, after a state change. */
private const val DOT_HALF_BREATHS = 5

/**
 * Quick-Settings style tile: big rounded square, icon over label, springy.
 *
 * [playing] pulses the tile softly while its effect runs. A greyed tile does nothing on its own, but
 * when [blockedReason] is set a tap calls [onBlocked], so the caller can say why, and the tile shakes
 * its head under the finger.
 */
@Composable
fun PixelTile(
    label: String,
    icon: ImageVector,
    accent: Color,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    playing: Boolean = false,
    blockedReason: String? = null,
    onBlocked: () -> Unit = {},
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = LocalHapticFeedback.current
    val container by animateColorAsState(
        if (enabled) accent.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceContainerHigh,
        label = "tileBg",
    )
    // Composed only while it plays, so an idle tile keeps no frame callback running.
    val pulse = if (playing) {
        rememberInfiniteTransition(label = "tilePlaying").animateFloat(
            initialValue = 0f,
            targetValue = 0.4f,
            animationSpec = infiniteRepeatable(tween(450), RepeatMode.Reverse),
            label = "tilePulse",
        )
    } else {
        null
    }
    val scope = rememberCoroutineScope()
    val shake = remember { Animatable(0f) }
    Column(
        modifier
            .graphicsLayer { translationX = shake.value.dp.toPx() }
            .pressSquash(pressed, min = 0.94f)
            // clip first: an unclipped ripple paints a rectangle outside the tile's rounded shape
            .clip(MaterialTheme.shapes.medium)
            .background(container)
            // Read in the draw phase, so the pulse redraws without recomposing.
            .drawBehind { pulse?.let { drawRect(accent.copy(alpha = it.value)) } }
            // A greyed tile must not play: the Live tests stayed tappable with HiLight switched off.
            .clickable(
                enabled = enabled || blockedReason != null,
                interactionSource = interaction,
                indication = ripple(),
                role = Role.Button,
            ) {
                if (enabled) {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onClick()
                } else {
                    haptics.performHapticFeedback(HapticFeedbackType.Reject)
                    scope.launch {
                        shake.snapTo(0f)
                        shake.animateTo(0f, SHAKE)
                    }
                    onBlocked()
                }
            }
            // TalkBack reads why the tile is grey before the user taps it.
            .semantics { if (!enabled && blockedReason != null) stateDescription = blockedReason }
            .padding(vertical = 14.dp, horizontal = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (enabled) accent else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
            color = if (enabled) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A short, soft "no", in dp. */
private val SHAKE = keyframes {
    durationMillis = 280
    -4f at 50
    4f at 120
    -2f at 180
    1f at 230
}

/** The Test that is playing now, for the button that stops it; null when none is. */
val LocalPreviewRun = compositionLocalOf<PreviewRun?> { null }

/** Starts a rule's own test. While that test plays the button says Stop and shows [testTimeLeft]. */
@Composable
fun TestButton(
    testing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = stringResource(R.string.common_test),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
) {
    // The 48 dp the button takes in a row stays outside, so the fill covers exactly what is drawn.
    Box(modifier.minimumInteractiveComponentSize(), propagateMinConstraints = true) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            FilledTonalButton(
                onClick = onClick,
                modifier = Modifier.testTimeLeft(testing),
                contentPadding = contentPadding,
            ) { ButtonLabel(if (testing) stringResource(R.string.common_stop) else label) }
        }
    }
}

/**
 * On a button that stops the test it started: a fill that drains towards the start edge with the
 * time that test has left. Only for a tonal button drawn at its own size.
 */
@Composable
fun Modifier.testTimeLeft(testing: Boolean): Modifier {
    val left = rememberTimeLeft(LocalPreviewRun.current.takeIf { testing })
    val fill = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.16f)
    return clip(ButtonDefaults.filledTonalShape).drawWithContent {
        drawContent()
        val width = size.width * left.floatValue
        if (width > 0f) {
            val start = if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f
            drawRect(fill, Offset(start, 0f), Size(width, size.height))
        }
    }
}

/**
 * How much of [run] is left, from 1 to 0; 0 without one, and with animations removed.
 *
 * It follows the clock the test itself ends by, not an animation, and moves in small steps, so a
 * minute-long test redraws the button a few times a second and never holds a frame callback.
 */
@Composable
private fun rememberTimeLeft(run: PreviewRun?): FloatState {
    val left = remember { mutableFloatStateOf(0f) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(run, lifecycleOwner) {
        left.floatValue = 0f
        if (run == null) return@LaunchedEffect
        // Only while the screen is started, like the countdown on Live. Coming back reads the clock and
        // the animator scale again.
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val still = currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f
            do {
                left.floatValue = if (still) 0f else run.left(SystemClock.elapsedRealtime())
                delay((run.durationMs / TIME_LEFT_STEPS).coerceAtLeast(TIME_LEFT_MIN_STEP_MS))
            } while (left.floatValue > 0f)
        }
    }
    return left
}

/** Steps of about a pixel on a phone-wide button's third. */
private const val TIME_LEFT_STEPS = 250

/** No faster than the LED previews beside it. */
private const val TIME_LEFT_MIN_STEP_MS = 33L

/** Font scale above which side-by-side controls stop fitting their words (U-05, font 2.0). */
private const val LARGE_FONT_SCALE = 1.3f

/** True when the user's font size is large enough that rows of controls should stack. */
@Composable
fun largeFont(): Boolean = LocalDensity.current.fontScale > LARGE_FONT_SCALE

/**
 * Equal-width buttons side by side, or stacked full width when that would cut a label to "Ex…":
 * at a large font size (U-05), and whenever a button's whole label doesn't fit its share of the
 * row, as at the largest display size, where "Import" showed as "Imp…" (NIT-6). [content] receives
 * the modifier each button should use; the group sets every button's width itself.
 */
@Composable
fun ButtonGroup(content: @Composable (Modifier) -> Unit) {
    val alwaysStack = largeFont()
    Layout(
        content = { content(Modifier) },
        modifier = Modifier.fillMaxWidth(),
    ) { buttons, constraints ->
        val width = constraints.maxWidth
        val rowGap = 10.dp.roundToPx()
        val stackGap = 8.dp.roundToPx()
        val count = buttons.size.coerceAtLeast(1)
        val share = ((width - rowGap * (count - 1)) / count).coerceAtLeast(0)
        val stack = alwaysStack || buttons.any { it.maxIntrinsicWidth(constraints.maxHeight) > share }
        val placeables = buttons.map {
            it.measure(Constraints.fixedWidth(if (stack) width else share))
        }
        val height = if (stack) {
            placeables.sumOf { it.height } + stackGap * (placeables.size - 1).coerceAtLeast(0)
        } else {
            placeables.maxOfOrNull { it.height } ?: 0
        }
        layout(width, height) {
            var offset = 0
            placeables.forEach { p ->
                if (stack) {
                    p.placeRelative(0, offset)
                    offset += p.height + stackGap
                } else {
                    p.placeRelative(offset, (height - p.height) / 2)
                    offset += share + rowGap
                }
            }
        }
    }
}

/** Big primary toggle row, haptic on change like the system's own switches. */
@Composable
fun PixelToggleRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    // The whole row is the switch, so TalkBack reads the title with the state and a tap anywhere
    // toggles it.
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onChange(it)
            },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Caption(subtitle)
            }
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** [trailing] sits between the label and the switch, or under the label at a large font size. */
@Composable
fun ToggleRow(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    onChange: (Boolean) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onChange(it)
            },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val stacked = largeFont()
        Column(
            Modifier.weight(1f).padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (stacked) trailing?.invoke()
        }
        if (!stacked && trailing != null) {
            trailing()
            Spacer(Modifier.width(12.dp))
        }
        Switch(checked = checked, enabled = enabled, onCheckedChange = null)
    }
}

/** First-use acknowledgement shared by global and per-notification face-down controls. */
@Composable
fun FaceDownConsentDialog(onAccepted: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        title = { Text(stringResource(R.string.face_down_notice_title)) },
        text = { Text(stringResource(R.string.face_down_notice_body)) },
        confirmButton = {
            TextButton(onClick = onAccepted) {
                ButtonLabel(stringResource(R.string.common_i_understand))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                ButtonLabel(stringResource(R.string.common_cancel))
            }
        },
    )
}

/** The app's one Snackbar host, provided by the Scaffold in MainActivity. */
val LocalSnackbar = staticCompositionLocalOf { SnackbarHostState() }

/** Shows the bars below, each of which a sideways swipe puts away. */
@Composable
fun SwipeableSnackbarHost(host: SnackbarHostState) {
    SnackbarHost(host) { data ->
        val swipe = rememberSwipeToDismissBoxState()
        LaunchedEffect(swipe.settledValue) {
            if (swipe.settledValue != SwipeToDismissBoxValue.Settled) data.dismiss()
        }
        SwipeToDismissBox(state = swipe, backgroundContent = {}) { Snackbar(data) }
    }
}

/**
 * Returns a function that shows "[message] · Undo" for about 10 seconds and runs the undo if tapped.
 * Deletes stay one tap; this is the way back (C-13, C-14).
 */
@Composable
fun rememberUndoBar(): (message: String, undo: () -> Unit) -> Unit =
    rememberActionBar(stringResource(R.string.common_undo), SnackbarDuration.Long)

/** The bar behind [rememberUndoBar], for another action: "[message] · [actionLabel]", or no action. */
@Composable
fun rememberActionBar(
    actionLabel: String?,
    duration: SnackbarDuration = SnackbarDuration.Short,
): (message: String, action: () -> Unit) -> Unit {
    val host = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    return remember(host, scope, actionLabel, duration) {
        { message, action ->
            scope.launch {
                host.currentSnackbarData?.dismiss()
                val result = host.showSnackbar(
                    message,
                    actionLabel = actionLabel,
                    duration = duration,
                )
                if (result == SnackbarResult.ActionPerformed) action()
            }
        }
    }
}

/** Slider drags hand the caller about 20 changes a second, not one per touch event. */
internal const val SLIDER_PUSH_INTERVAL_MS = 50L

/**
 * While a slider is dragged its thumb follows a local value, and the caller, which saves to prefs
 * and pushes to the renderer, hears at most one change per [SLIDER_PUSH_INTERVAL_MS] plus the final
 * value on release (C-16).
 */
class SliderDrag {
    private var dragValue by mutableStateOf<Float?>(null)
    private var lastPushMs = 0L

    fun shown(value: Float): Float = dragValue ?: value

    fun change(value: Float, onChange: (Float) -> Unit) {
        dragValue = value
        val now = SystemClock.uptimeMillis()
        if (now - lastPushMs >= SLIDER_PUSH_INTERVAL_MS) {
            lastPushMs = now
            onChange(value)
        }
    }

    fun finish(onChange: (Float) -> Unit) {
        dragValue?.let(onChange)
        dragValue = null
    }
}

@Composable
fun rememberSliderDrag(): SliderDrag = remember { SliderDrag() }

/** Slider with the value shown in a tonal badge that animates as it changes. */
@Composable
fun PixelSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    /** For millisecond-valued sliders, lets the value pill accept an exact duration in seconds. */
    typeInSeconds: Boolean = false,
    /** Stops between the two ends of [range]; 0 is a smooth slider. */
    steps: Int = 0,
    // Composable because the value badge often shows a duration, and a duration's units come from
    // resources now that they have to be translated.
    format: @Composable (Float) -> String = { "%.0f".format(it) },
) {
    var typing by remember { mutableStateOf(false) }
    val drag = rememberSliderDrag()
    val shownValue = drag.shown(value)
    val shownText = format(shownValue)
    val editSecondsLabel = if (typeInSeconds) {
        stringResource(R.string.duration_edit_seconds_action)
    } else {
        null
    }
    Column {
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
                modifier = if (typeInSeconds) {
                    Modifier
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(CircleShape)
                        .clickable(
                            onClickLabel = editSecondsLabel,
                            role = Role.Button,
                        ) { typing = true }
                } else {
                    Modifier
                },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    Modifier
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        shownText,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    // Shows that the value can be typed; the badge itself names the action.
                    if (typeInSeconds) {
                        Icon(
                            Icons.Rounded.Edit,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(14.dp).scale(scaleX = -1f, scaleY = 1f),
                        )
                    }
                }
            }
        }
        Slider(
            value = shownValue,
            onValueChange = { drag.change(it, onChange) },
            onValueChangeFinished = { drag.finish(onChange) },
            valueRange = range,
            steps = steps,
            // The Slider is its own semantics node, so it needs its own name and spoken value.
            modifier = Modifier.semantics {
                contentDescription = label
                stateDescription = shownText
            },
            colors = SliderDefaults.colors(
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            ),
        )
    }

    if (typing) {
        var text by remember { mutableStateOf(secondsText(value)) }
        val typedMs = parseDurationSeconds(
            text = text,
            minMs = range.start.toInt(),
            maxMs = range.endInclusive.toInt(),
        )
        AlertDialog(
            onDismissRequest = { typing = false },
            shape = MaterialTheme.shapes.extraLarge,
            title = { Text(label) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.duration_seconds_field)) },
                    isError = typedMs == null,
                    supportingText = if (typedMs != null) null else {
                        {
                            Text(
                                stringResource(
                                    R.string.duration_range_hint,
                                    secondsText(range.start),
                                    secondsText(range.endInclusive),
                                )
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = typedMs != null,
                    onClick = {
                        typedMs?.let { onChange(it.toFloat()) }
                        typing = false
                    },
                ) { ButtonLabel(stringResource(R.string.common_save)) }
            },
            dismissButton = {
                TextButton(onClick = { typing = false }) {
                    ButtonLabel(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

/**
 * Button text that never wraps.
 *
 * Buttons sharing a row are equal width, so a label that wraps makes one button taller than its
 * neighbours — which is exactly how the row ends up looking crooked. A button with a row of its own
 * has no neighbours, so a long label may take two [maxLines] there.
 */
@Composable
fun ButtonLabel(text: String, maxLines: Int = 1) {
    Text(
        text,
        maxLines = maxLines,
        softWrap = maxLines > 1,
        textAlign = TextAlign.Center,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        style = MaterialTheme.typography.labelLarge,
    )
}

/** Pill segmented selector — the control Pixel uses for small either/or choices. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> SegmentedSelector(
    options: List<T>,
    selected: T,
    // Composable because every caller resolves the label from resources, and pre-building a map of
    // them outside the lambda is a workaround rather than a design.
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    if (largeFont()) {
        // At a large font a single word such as "Shizuku" no longer fits a third of the row and
        // broke mid-word (NIT-3). Stack the choices as full-width radio rows instead, like the
        // other large-font layouts.
        Column(modifier.fillMaxWidth().selectableGroup()) {
            options.forEach { option ->
                val isSelected = option == selected
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .selectable(
                            selected = isSelected,
                            role = Role.RadioButton,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onSelect(option)
                            },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    RadioButton(selected = isSelected, onClick = null)
                    Text(label(option), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        return
    }
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth().selectableGroup()) {
        options.forEachIndexed { i, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onSelect(option)
                },
                shape = SegmentedButtonDefaults.itemShape(index = i, count = options.size),
                label = { Text(label(option), style = MaterialTheme.typography.labelLarge) },
            )
        }
    }
}

/**
 * Two-step confirmation, used before letting the LEDs stay on longer than 30 seconds.
 *
 * Deliberately two dialogs rather than one: the first explains, the second makes the user commit. Any
 * dismissal anywhere cancels, so the safe default survives an accidental tap.
 */
@Composable
fun DoubleConfirm(
    firstTitle: String,
    firstBody: String,
    secondTitle: String,
    secondBody: String,
    confirmLabel: String,
    onConfirmed: () -> Unit,
    onCancelled: () -> Unit,
) {
    var step by remember { mutableIntStateOf(1) }
    val title = if (step == 1) firstTitle else secondTitle
    val body = if (step == 1) firstBody else secondBody

    AlertDialog(
        onDismissRequest = onCancelled,
        shape = MaterialTheme.shapes.extraLarge,
        title = { Text(title) },
        text = { Text(body, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            TextButton(
                onClick = { if (step == 1) step = 2 else onConfirmed() },
            ) {
                ButtonLabel(
                    if (step == 1) stringResource(R.string.common_continue) else confirmLabel
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onCancelled) {
                ButtonLabel(stringResource(R.string.common_keep_it_short))
            }
        },
    )
}

/** Slider whose upper range is gated behind [DoubleConfirm]. */
@Composable
fun GatedDurationSlider(
    label: String,
    valueMs: Int,
    safeMaxMs: Int,
    extendedMaxMs: Int,
    minMs: Int,
    unlockLabel: String,
    warnFirst: Pair<String, String>,
    warnSecond: Pair<String, String>,
    onChange: (Int) -> Unit,
) {
    var unlocked by remember { mutableStateOf(valueMs > safeMaxMs) }
    var asking by remember { mutableStateOf(false) }

    // Loading a saved long duration must expose its full range, but moving back below the warning
    // threshold must not revoke consent or collapse the slider in the middle of a drag.
    LaunchedEffect(valueMs > safeMaxMs) {
        if (valueMs > safeMaxMs) unlocked = true
    }

    PixelSlider(
        label = label,
        value = valueMs.toFloat(),
        range = minMs.toFloat()..(if (unlocked) extendedMaxMs else safeMaxMs).toFloat(),
        onChange = { onChange(it.toInt()) },
        typeInSeconds = true,
    ) { formatDuration(it.toInt()) }

    ToggleRow(unlockLabel, unlocked) { wanted ->
        if (wanted) {
            asking = true
        } else {
            unlocked = false
            if (valueMs > safeMaxMs) onChange(safeMaxMs)
        }
    }

    if (asking) {
        DoubleConfirm(
            firstTitle = warnFirst.first,
            firstBody = warnFirst.second,
            secondTitle = warnSecond.first,
            secondBody = warnSecond.second,
            confirmLabel = stringResource(R.string.common_i_understand),
            onConfirmed = {
                asking = false
                unlocked = true
            },
            onCancelled = { asking = false },
        )
    }
}

/** Sub-second values must not read as "0s", which is what integer seconds would give. */
@Composable
fun formatDuration(ms: Int): String = when {
    ms >= 60_000 -> {
        val m = ms / 60_000
        val s = (ms % 60_000) / 1000
        if (s == 0) stringResource(R.string.duration_minutes, m)
        else stringResource(R.string.duration_minutes_seconds, m, s)
    }
    // Rounded, so 10.9 s reads 11s rather than 10s.
    ms >= 10_000 -> stringResource(R.string.duration_seconds, (ms + 500) / 1000)
    // The fraction is formatted with the default locale so that a comma decimal separator appears
    // where that is what a reader expects.
    ms >= 1_000 -> stringResource(R.string.duration_seconds_fraction, "%.1f".format(ms / 1000f))
    else -> stringResource(R.string.duration_ms, ms)
}
