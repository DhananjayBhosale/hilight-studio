package com.hilight.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A button on its own (Apps' "+ Add …" buttons, Setup's actions) on a 360 dp phone, where a card
 * leaves it about 291 dp. Its label was held to one line, so at font size 2.0 it read "+ Add
 * microphone …", "Open notification a…" and "Forget remembered …". A label that does not fit now takes
 * more lines; one that fits is unchanged.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ButtonLabelFitTest {
    @get:Rule val compose = createComposeRule()

    private val cardWidth = 291.dp

    private fun show(fontScale: Float, labels: List<String>, withIcon: Boolean) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                HiLightTheme(dynamicColor = false) {
                    Column { for (label in labels) Box(Modifier.width(cardWidth)) {
                        if (withIcon) {
                            Button(onClick = {}, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Rounded.Add, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                ButtonLabel(label, maxLines = 3)
                            }
                        } else {
                            FilledTonalButton(onClick = {}) { ButtonLabel(label, maxLines = 3) }
                        }
                    } }
                }
            }
        }
        compose.mainClock.advanceTimeBy(500)
    }

    private fun layoutOf(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
        return results.first()
    }

    /** Every character is laid out, and nothing is replaced by "…". */
    private fun assertShownInFull(label: String) {
        val layout = layoutOf(label)
        val last = layout.lineCount - 1
        for (line in 0..last) assertFalse("\"$label\" line $line is ellipsized", layout.isLineEllipsized(line))
        assertEquals("\"$label\" is cut short", label.length, layout.getLineEnd(last))
    }

    /** English breaks only between words ("Add microphone / or camera light", not "micro / phone"). */
    private fun assertBreaksBetweenWords(label: String) {
        val layout = layoutOf(label)
        for (line in 0 until layout.lineCount - 1) {
            val end = layout.getLineEnd(line)
            assertTrue("\"$label\" breaks inside a word after line $line", label[end - 1] == ' ' || label[end] == ' ')
        }
    }

    @Test
    fun `add buttons read in full at font size 2`() {
        val labels = listOf("Add microphone or camera light", "Add microphone or camera light for this app", "Add app rule")
        show(fontScale = 2f, labels = labels, withIcon = true)
        for (label in labels) {
            assertShownInFull(label)
            assertBreaksBetweenWords(label)
        }
    }

    @Test
    fun `Setup actions read in full at font size 2`() {
        val labels = listOf("Open notification access", "Forget remembered chats", "Copy LED diagnostics")
        show(fontScale = 2f, labels = labels, withIcon = false)
        for (label in labels) {
            assertShownInFull(label)
            assertBreaksBetweenWords(label)
        }
    }

    @Test
    fun `Japanese add buttons read in full at the default size`() {
        val labels = listOf("マイク・カメラの点灯を追加", "このアプリのマイク・カメラの点灯を追加")
        show(fontScale = 1f, labels = labels, withIcon = true)
        for (label in labels) {
            assertShownInFull(label)
        }
    }

    @Test
    fun `a label that fits keeps one line`() {
        show(fontScale = 1f, labels = listOf("Add privacy activity"), withIcon = true)
        assertEquals(1, layoutOf("Add privacy activity").lineCount)
    }
}
