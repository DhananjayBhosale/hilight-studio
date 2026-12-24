package com.hilight.studio

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

/** What the screens' motion depends on: when it runs, where it lands, and that nothing steps. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w411dp-h914dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MotionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `a preview's time left runs from 1 to 0 and stays there`() {
        val run = PreviewRun(startedAt = 10_000, durationMs = 4_000)
        assertEquals(1f, run.left(10_000), 0f)
        assertEquals(0.25f, run.left(13_000), 0.001f)
        assertEquals(0f, run.left(20_000), 0f)
        assertEquals("a clock that is behind", 1f, run.left(9_000), 0f)
    }

    @Test
    fun `a rule is found at its place in the list`() {
        val a = AppRule(pkg = "a", label = "A")
        val b1 = AppRule(pkg = "b", label = "B")
        val b2 = AppRule(pkg = "b", label = "B", trigger = Trigger.FOREGROUND)
        val c = AppRule(pkg = "c", label = "C")
        val groups = listOf("a" to listOf(a), "b" to listOf(b1, b2), "c" to listOf(c))
        val mic = PrivacyRule.default(PrivacyActivity.MICROPHONE, "a", "A")
        val camera = PrivacyRule.default(PrivacyActivity.CAMERA, "a", "A")
        fun index(key: String, collapsed: List<String> = emptyList()) =
            ruleItemIndex(groups, collapsed, listOf(mic, camera), key)
        // 0 is the header card, 2 the header of b's group, 6 the header of the privacy rules.
        assertEquals(1, index(ruleTestKey(a)))
        assertEquals(4, index(ruleTestKey(b2)))
        assertEquals(5, index(ruleTestKey(c)))
        assertEquals(8, index(privacyTestKey(camera)))
        assertEquals("a folded group shows its header", 2, index(ruleTestKey(b2), listOf("b")))
        assertEquals(3, index(ruleTestKey(c), listOf("b")))
        assertEquals(5, index(privacyTestKey(mic), listOf("b")))
        assertNull(index("gone"))
    }

    @Test
    fun `lazy keys stay unique`() {
        val used = HashSet<String>()
        assertEquals(listOf("x", "x#1", "x#2", "y"), listOf("x", "x", "x", "y").map(used::addUnique))
    }

    @Test
    fun `a test button takes the room of the button it replaced`() {
        compose.mainClock.autoAdvance = false
        // At 230 dp the long label no longer fits its third, and the group stacks.
        val widths = listOf(320, 230)
        compose.setContent {
            HiLightTheme(dynamicColor = false) {
                Column {
                    for (width in widths) for (testing in listOf(false, true)) Column(Modifier.width(width.dp)) {
                        val label = if (testing) stringResource(R.string.common_stop) else "Test this"
                        ButtonGroup {
                            FilledTonalButton(onClick = {}, modifier = it) { ButtonLabel("Edit") }
                            Box(it.testTag("plain-$width-$testing"), propagateMinConstraints = true) {
                                FilledTonalButton(onClick = {}) { ButtonLabel(label) }
                            }
                        }
                        ButtonGroup {
                            FilledTonalButton(onClick = {}, modifier = it) { ButtonLabel("Edit") }
                            TestButton(testing, {}, it.testTag("test-$width-$testing"), "Test this")
                        }
                    }
                }
            }
        }
        for (width in widths) for (testing in listOf(false, true)) {
            val plain = compose.onNodeWithTag("plain-$width-$testing").getUnclippedBoundsInRoot()
            val test = compose.onNodeWithTag("test-$width-$testing").getUnclippedBoundsInRoot()
            assertEquals(plain.left, test.left)
            assertEquals(plain.right, test.right)
            assertEquals(plain.bottom - plain.top, test.bottom - test.top)
        }
    }

    @Test
    fun `what is on its way out takes no taps and is not read out`() {
        compose.mainClock.autoAdvance = false
        var open by mutableStateOf(true)
        var taps = 0
        compose.setContent {
            HiLightTheme(dynamicColor = false) {
                Column(Modifier.testTag("subject")) {
                    Swap(if (open) "On" else "Off") { Text(it) }
                    Unfold(open, control = {}) {
                        Box(Modifier.width(200.dp).height(200.dp).clickable { taps++ }) { Text("Option") }
                    }
                }
            }
        }
        val tapOption = {
            compose.onNodeWithTag("subject").performTouchInput { click(Offset(100.dp.toPx(), 60.dp.toPx())) }
            compose.mainClock.advanceTimeBy(32)
        }
        tapOption()
        assertEquals("open, the option answers", 1, taps)
        compose.change { open = false }
        compose.mainClock.advanceTimeBy(32)
        tapOption()
        assertEquals("closing, it does not", 1, taps)
        compose.onNodeWithText("Off").assertExists()
        compose.onNodeWithText("On").assertDoesNotExist()
        compose.onNodeWithText("Option").assertDoesNotExist()
    }

    @Test
    fun `nothing in a swap answers a touch until the new content is there`() {
        compose.mainClock.autoAdvance = false
        var byDay by mutableStateOf(true)
        val taps = mutableListOf<String>()
        compose.setContent {
            HiLightTheme(dynamicColor = false) {
                Box(Modifier.testTag("subject")) {
                    Swap(byDay) { days ->
                        Box(Modifier.width(200.dp).height(200.dp).clickable { taps += if (days) "days" else "times" })
                    }
                }
            }
        }
        val tap = {
            compose.onNodeWithTag("subject").performTouchInput { click(center) }
            compose.mainClock.advanceTimeBy(32)
        }
        tap()
        assertEquals("at rest it answers", listOf("days"), taps)
        compose.change { byDay = false }
        compose.mainClock.advanceTimeBy(32)
        tap()
        assertEquals("halfway neither does", listOf("days"), taps)
        compose.mainClock.advanceTimeBy(1_000)
        tap()
        assertEquals(listOf("days", "times"), taps)
    }

    @Test
    fun `a line that changes stays the same line for TalkBack`() {
        compose.mainClock.autoAdvance = false
        var connected by mutableStateOf(true)
        compose.setContent {
            HiLightTheme(dynamicColor = false) {
                Column {
                    SwapText(if (connected) "8 LEDs" else "not connected") { Text(it) }
                    CountCaption(if (connected) 4 else 3) { "$it saved" }
                }
            }
        }
        val line = compose.onNodeWithText("8 LEDs").fetchSemanticsNode().id
        val count = compose.onNodeWithText("4 saved").fetchSemanticsNode().id
        compose.change { connected = false }
        repeat(20) {
            compose.mainClock.advanceTimeByFrame()
            assertEquals(line, compose.onNodeWithText("not connected").fetchSemanticsNode().id)
            assertEquals(count, compose.onNodeWithText("3 saved").fetchSemanticsNode().id)
            compose.onNodeWithText("8 LEDs").assertDoesNotExist()
        }
    }

    @Test
    fun `the auto-off countdown never says 0 and keeps its time on the way out`() {
        compose.mainClock.autoAdvance = false
        fun inMs(ms: Long) = SystemClock.elapsedRealtime() + ms
        var until by mutableLongStateOf(inMs(2_500))
        var current by mutableStateOf(true)
        compose.setContent {
            HiLightTheme(dynamicColor = false) { SafetyState(MainLight.LIT, current, until) {} }
        }
        fun pass(ms: Long) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
            compose.mainClock.advanceTimeBy(600)
        }
        compose.onNodeWithText("Turns off in 3s").assertExists()
        pass(1_000)
        compose.onNodeWithText("Turns off in 2s").assertExists()
        pass(5_000)
        compose.onNodeWithText("Turns off in 2s").assertExists()
        compose.change { until = inMs(9_500) }
        pass(0)
        compose.onNodeWithText("Turns off in 10s").assertExists()
        compose.change { current = false }
        pass(3_000)
        compose.onNodeWithText("Turns off in 10s").assertExists()
    }

    @Test
    fun `the stop button is filled from its start edge for the time left`() {
        compose.mainClock.autoAdvance = false
        var run by mutableStateOf<PreviewRun?>(PreviewRun(SystemClock.elapsedRealtime() - 2_000, durationMs = 4_000))
        compose.setContent {
            HiLightTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalPreviewRun provides run) {
                    Column(Modifier.width(200.dp)) {
                        for (direction in LayoutDirection.entries) {
                            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                                TestButton(testing = true, {}, Modifier.fillMaxWidth().testTag("$direction"), "Test")
                            }
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(64)
        val halves = { tag: String -> compose.onNodeWithTag(tag).filledQuarters() }
        assertEquals(listOf(true, true, false, false), halves("Ltr"))
        assertEquals(listOf(false, false, true, true), halves("Rtl"))
        compose.change { run = PreviewRun(SystemClock.elapsedRealtime(), durationMs = 4_000) }
        compose.mainClock.advanceTimeBy(64)
        assertEquals("another test starts full", listOf(true, true, true, true), halves("Ltr"))
        compose.change { run = null }
        compose.mainClock.advanceTimeBy(64)
        assertEquals("stopped", listOf(false, false, false, false), halves("Ltr"))
    }

    @Test
    fun `options unfold and fold without a step`() {
        var open by mutableStateOf(false)
        val heights = heightsWhile({ open = !open }) {
            Unfold(open, control = { Box(Modifier.fillMaxWidth().height(40.dp)) }) {
                Box(Modifier.fillMaxWidth().height(100.dp))
                Box(Modifier.fillMaxWidth().height(50.dp))
            }
        }
        assertEquals("closed takes the control's height only", 40f, heights.first().first(), 0.5f)
        assertEquals("two rows and their gaps", 40f + 10 + 100 + 10 + 50, heights.first().last(), 0.5f)
        assertEquals(40f, heights.last().last(), 0.5f)
        heights.forEach(::assertSmooth)
    }

    @Test
    fun `a single short option has no step for its gap`() {
        var open by mutableStateOf(false)
        heightsWhile({ open = !open }) {
            Unfold(open, control = { Box(Modifier.fillMaxWidth().height(40.dp)) }) {
                Box(Modifier.fillMaxWidth().height(20.dp))
            }
        }.forEach(::assertSmooth)
    }

    @Test
    fun `a switch flipped back halfway turns around where it is`() {
        var open by mutableStateOf(false)
        val heights = heightsWhile({ open = !open }, frames = 6) {
            Unfold(open, control = {}) { Box(Modifier.fillMaxWidth().height(200.dp)) }
        }
        val halfway = heights.first().last()
        assertTrue("$halfway is between closed and open", halfway in 20f..200f)
        assertTrue("no jump at the turn: $heights", kotlin.math.abs(heights.last()[1] - halfway) < 210 * MAX_STEP)
    }

    @Test
    fun `a note unfolds, swaps and folds without a step`() {
        var note by mutableStateOf<Int?>(null)
        val next = listOf(40, 90, null).iterator()
        val heights = heightsWhile({ note = next.next() }, times = 3) {
            Reveal(note) { Box(Modifier.fillMaxWidth().height(it.dp)) }
        }
        assertEquals(listOf(50f, 100f, 0f), heights.map { it.last() })
        heights.forEach(::assertSmooth)
    }

    /** The height of [content] on every frame after each of [times] calls of [change]. */
    private fun heightsWhile(
        change: () -> Unit,
        times: Int = 2,
        frames: Int = 75,
        content: @androidx.compose.runtime.Composable () -> Unit,
    ): List<List<Float>> {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            HiLightTheme(dynamicColor = false) {
                Box(Modifier.width(300.dp).testTag("subject")) { content() }
            }
        }
        compose.mainClock.advanceTimeBy(100)
        val height = { compose.onNodeWithTag("subject").getUnclippedBoundsInRoot().run { (bottom - top).value } }
        return List(times) {
            val seen = mutableListOf(height())
            compose.change(change)
            repeat(frames) {
                compose.mainClock.advanceTimeByFrame()
                seen += height()
            }
            seen
        }
    }

    /** No frame moves more than [MAX_STEP] of the way, where a jump moves all of it or a whole gap. */
    private fun assertSmooth(heights: List<Float>) {
        val way = kotlin.math.abs(heights.last() - heights.first())
        val steps = heights.zipWithNext { a, b -> kotlin.math.abs(b - a) }
        assertTrue("largest step ${steps.max()} of $way: $heights", steps.max() < way * MAX_STEP)
    }

    private companion object {
        const val MAX_STEP = 0.25f
    }
}

/** Changes state as a tap would, and lets Compose see it before the clock moves on. */
private fun ComposeContentTestRule.change(block: () -> Unit) {
    runOnUiThread {
        block()
        Snapshot.sendApplyNotifications()
    }
    waitForIdle()
}

/** For each quarter of a button, whether it is darker than an empty one: read near the top, clear of its label. */
private fun SemanticsNodeInteraction.filledQuarters(): List<Boolean> {
    val pixels = captureToImage().toPixelMap()
    // The button is 40 dp high in the middle of the 48 dp it takes.
    val y = pixels.height * 3 / 16
    val shades = listOf(3, 6, 10, 13).map { pixels[pixels.width * it / 16, y].luminance() }
    return shades.map { it < EMPTY_BUTTON_LUMINANCE }
}

private const val EMPTY_BUTTON_LUMINANCE = 0.68f

/** With "Remove animations" on, the end state is there at once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w411dp-h914dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MotionRemovedTest {
    @get:Rule val compose = createComposeRule(
        object : MotionDurationScale {
            override val scaleFactor = 0f
        },
    )

    @Test
    fun `options open at once`() {
        compose.mainClock.autoAdvance = false
        var open by mutableStateOf(false)
        compose.setContent {
            HiLightTheme(dynamicColor = false) {
                Box(Modifier.width(300.dp).testTag("subject")) {
                    Unfold(open, control = {}) { Box(Modifier.fillMaxWidth().height(200.dp)) }
                }
            }
        }
        compose.change { open = true }
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        val bounds = compose.onNodeWithTag("subject").getUnclippedBoundsInRoot()
        assertEquals(210f, (bounds.bottom - bounds.top).value, 0.5f)
    }

    @Test
    fun `the stop button has no moving fill`() {
        compose.mainClock.autoAdvance = false
        val run = PreviewRun(SystemClock.elapsedRealtime(), durationMs = 4_000)
        compose.setContent {
            HiLightTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalPreviewRun provides run) {
                    TestButton(testing = true, {}, Modifier.width(200.dp).testTag("subject"), "Test")
                }
            }
        }
        compose.mainClock.advanceTimeBy(64)
        assertEquals(listOf(false, false, false, false), compose.onNodeWithTag("subject").filledQuarters())
    }
}
