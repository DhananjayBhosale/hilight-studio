package com.hilight.studio

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/**
 * The app's one set of durations and springs, so every screen moves the same way: a fast start, a
 * soft stop, no bounce on anything larger than a chip, and a way out that is quicker than the way in.
 *
 * Compose follows Android's animator duration scale itself. With "Remove animations" on, everything
 * built on these specs shows its end state at once.
 */
internal object Motion {
    const val FADE_IN_MS = 180
    const val FADE_OUT_MS = 100
    const val COLOUR_MS = 200

    /** Small things under the finger: a pressed tile, a picked chip or swatch. */
    val touch: FiniteAnimationSpec<Float> = spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium)

    /** Chevrons that turn with what they open. */
    val turn: FiniteAnimationSpec<Float> = spring(DAMPING, STANDARD)

    /** Rows and cards that move to a new place. */
    val place: FiniteAnimationSpec<IntOffset> = spring(DAMPING, STANDARD, IntOffset.VisibilityThreshold)

    /** Containers that take the size of new content. */
    val resize: FiniteAnimationSpec<IntSize> = spring(DAMPING, STANDARD, IntSize.VisibilityThreshold)

    val unfold = expandVertically(resize, expandFrom = Alignment.Top) + fadeIn(tween(FADE_IN_MS))
    val fold = shrinkVertically(
        spring(DAMPING, LEAVING, IntSize.VisibilityThreshold), shrinkTowards = Alignment.Top,
    ) + fadeOut(tween(FADE_OUT_MS))

    /**
     * One container, new content: the old fades out, then the new fades in while the size follows.
     * [clip] keeps tall content inside the size it is growing into, off what is below it.
     */
    fun <S> swap(clip: Boolean = false): AnimatedContentTransitionScope<S>.() -> ContentTransform = {
        (fadeIn(tween(150, delayMillis = 60)) togetherWith fadeOut(tween(FADE_OUT_MS))) using
            SizeTransform(clip) { _, _ -> resize }
    }

    private const val DAMPING = 0.9f
    private const val STANDARD = 400f
    private const val LEAVING = 700f
}

/** A lazy item that fades in and out, and slides to its new place when the list around it changes. */
internal fun LazyItemScope.listMotion(): Modifier = Modifier.animateItem(
    fadeInSpec = tween(Motion.FADE_IN_MS),
    placementSpec = Motion.place,
    fadeOutSpec = tween(Motion.FADE_OUT_MS),
)

/** Scales in the layer: the frames of the animation redraw and never recompose what is inside. */
internal fun Modifier.scaledBy(scale: State<Float>): Modifier = graphicsLayer {
    scaleX = scale.value
    scaleY = scale.value
}

/** Scrolls to the item at [index] unless all of it is on screen already. */
internal suspend fun LazyListState.showItem(index: Int) {
    // One frame first, so the list has measured the item that was just added.
    withFrameNanos { }
    if (index !in 0 until layoutInfo.totalItemsCount) return
    val whole = layoutInfo.visibleItemsInfo.any {
        it.index == index && it.offset >= layoutInfo.viewportStartOffset &&
            it.offset + it.size <= layoutInfo.viewportEndOffset
    }
    if (!whole) animateScrollToItem(index)
}

/**
 * For content on its way out. It is still drawn while it fades, but the state it belongs to is gone:
 * a tap must not reach it (a late tap on a closing option would switch that option back on), and
 * TalkBack must read only what is current.
 */
internal fun Modifier.leaving(leaving: Boolean): Modifier =
    if (leaving) clearAndSetSemantics { }.untouchable(true) else this

/** While [untouchable], no touch gets through to what is inside. */
private fun Modifier.untouchable(untouchable: Boolean): Modifier = if (!untouchable) this else {
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }
}

/**
 * Shows [target] with [Motion.swap]; what it replaces is [leaving]. What arrives lies on top of it from
 * the first frame, still invisible, so it takes touches only once it is there.
 */
@Composable
internal fun <S> Swap(
    target: S,
    modifier: Modifier = Modifier,
    clip: Boolean = false,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable (S) -> Unit,
) {
    AnimatedContent(
        targetState = target,
        modifier = modifier,
        transitionSpec = Motion.swap(clip),
        contentAlignment = contentAlignment,
        label = "swap",
    ) { shown ->
        val gone = shown != target
        val arriving = !gone && transition.currentState != EnterExitState.Visible
        Box(Modifier.leaving(gone).untouchable(arriving)) { content(shown) }
    }
}

/**
 * One line of [text] that changes in place. For TalkBack it is one node whose text changes, so its focus
 * stays there; the two lines that cross in the animation are only drawn.
 */
@Composable
internal fun SwapText(text: String, modifier: Modifier = Modifier, content: @Composable (String) -> Unit) {
    Swap(text, modifier.readAs(text), contentAlignment = Alignment.CenterStart, content = content)
}

private fun Modifier.readAs(text: String) = clearAndSetSemantics { this.text = AnnotatedString(text) }

/**
 * A [control] and the options that belong to it, which unfold from under it while [open].
 *
 * The gap above the options is inside the part that moves, so a card whose rows are [gap] apart
 * keeps that rhythm and nothing steps at the start or the end.
 */
@Composable
internal fun Unfold(
    open: Boolean,
    control: @Composable () -> Unit,
    gap: Dp = 10.dp,
    options: @Composable ColumnScope.() -> Unit,
) {
    Column {
        control()
        AnimatedVisibility(visible = open, enter = Motion.unfold, exit = Motion.fold) {
            Column(
                Modifier.leaving(!open).padding(top = gap),
                verticalArrangement = Arrangement.spacedBy(gap),
                content = options,
            )
        }
    }
}

/**
 * What belongs under the row above it while [value] is set: it unfolds when a value arrives, folds
 * away with the value it had, and swaps in place when one value follows another.
 */
@Composable
internal fun <T : Any> Reveal(value: T?, gap: Dp = 10.dp, content: @Composable (T) -> Unit) {
    Swap(value, clip = true) { shown ->
        // Full width when empty too, so only the height moves.
        Box(Modifier.fillMaxWidth().padding(top = if (shown == null) 0.dp else gap)) {
            if (shown != null) content(shown)
        }
    }
}

/** Points down on something folded and turns up as it opens. */
@Composable
internal fun ExpandChevron(expanded: Boolean) {
    val turn = animateFloatAsState(if (expanded) 180f else 0f, Motion.turn, label = "chevron")
    Icon(
        Icons.Rounded.ExpandMore,
        contentDescription = null,
        modifier = Modifier.graphicsLayer { rotationZ = turn.value },
    )
}

/** A caption with a count in it: a larger count arrives from below, a smaller one from above. */
@Composable
internal fun CountCaption(count: Int, text: @Composable (Int) -> String) {
    AnimatedContent(
        targetState = count,
        modifier = Modifier.readAs(text(count)),
        transitionSpec = {
            val from = if (targetState > initialState) 1 else -1
            (slideInVertically(Motion.place) { from * it / 2 } + fadeIn(tween(Motion.FADE_IN_MS))) togetherWith
                (slideOutVertically(Motion.place) { -from * it / 2 } + fadeOut(tween(Motion.FADE_OUT_MS))) using
                SizeTransform(clip = false) { _, _ -> Motion.resize }
        },
        contentAlignment = Alignment.CenterEnd,
        label = "count",
    ) { Caption(text(it)) }
}
