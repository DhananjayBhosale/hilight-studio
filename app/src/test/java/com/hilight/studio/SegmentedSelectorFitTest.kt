package com.hilight.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The rule editor's trigger switch ("On notification | While open") in a dialog on a 360 dp phone,
 * about 272 dp wide. At font size 2.0 even the smallest shared label size left "✓ On notific…", and in
 * Japanese "アプリ表…". The options now take a row each there; where they fit, nothing changes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SegmentedSelectorFitTest {
    @get:Rule val compose = createComposeRule()

    private var labels = listOf("On notification", "While open")
    private var picked: String? = null

    private fun show(fontScale: Float) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                HiLightTheme(dynamicColor = false) {
                    Box(Modifier.width(272.dp)) {
                        var selected by remember { mutableStateOf(labels.first()) }
                        SegmentedSelector(
                            options = labels,
                            selected = selected,
                            label = { it },
                            onSelect = { selected = it; picked = it },
                        )
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(500)
    }

    private fun layoutOf(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!(results)
        return results.first()
    }

    private fun assertShownInFull(label: String) {
        val layout = layoutOf(label)
        val last = layout.lineCount - 1
        for (line in 0..last) assertFalse("\"$label\" line $line is ellipsized", layout.isLineEllipsized(line))
        assertEquals("\"$label\" is cut short", label.length, layout.getLineEnd(last))
    }

    @Test
    fun `at font size 2 every option reads in full and can still be picked`() {
        show(fontScale = 2f)
        for (label in labels) assertShownInFull(label)
        compose.onNodeWithText("While open", useUnmergedTree = true).performClick()
        compose.mainClock.advanceTimeBy(500)
        assertEquals("While open", picked)
        for (label in labels) assertShownInFull(label)
    }

    @Test
    fun `Japanese options read in full at font size 2`() {
        labels = listOf("通知時", "アプリ表示中")
        show(fontScale = 2f)
        for (label in labels) assertShownInFull(label)
    }

    @Test
    fun `at the default size the options share one row`() {
        show(fontScale = 1f)
        val tops = labels.map { compose.onNodeWithText(it, useUnmergedTree = true).getUnclippedBoundsInRoot().top }
        assertEquals("one row", 1, tops.distinct().size)
        for (label in labels) assertShownInFull(label)
    }
}
