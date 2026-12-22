package com.hilight.studio

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import android.os.Looper
import org.robolectric.Shadows.shadowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The rule editor keeps its draft across a font or language change (`RuleEditorSaveTest`); a picker
 * opened from it must survive the same recreation, not close and leave the person wondering where it
 * went.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class RuleEditorPickerRestoreTest {
    @get:Rule val compose = createComposeRule()

    private val pickerTitle = "Use saved preset"

    /** Time is advanced by hand; the looks are static ones, because an animated preview never goes idle. */
    private fun settle(ms: Long = 1_000) {
        compose.mainClock.autoAdvance = false
        repeat((ms / 100).toInt()) {
            compose.mainClock.advanceTimeBy(100)
            shadowOf(Looper.getMainLooper()).idle()
        }
        compose.waitForIdle()
    }

    @Test
    fun `an open preset picker survives recreation`() {
        val restore = StateRestorationTester(compose)
        var compositions = 0
        restore.setContent {
            remember { compositions++ }
            MaterialTheme {
                RuleEditorDialog(
                    rule = AppRule(pkg = "com.example.chat", label = "Chat", pattern = Pattern.SOLID, stableId = "rule-1"),
                    isNew = false,
                    existing = emptyList(),
                    presets = listOf(Preset("Evening", Ambient(pattern = Pattern.SOLID))),
                    learnedPackages = emptySet(),
                    chatIsGroup = false,
                    screenOffOnly = false,
                    testing = false,
                    onDismiss = {},
                    onSave = {},
                    onTest = {},
                    faceDownNoticeAccepted = true,
                    faceDownSensorAvailable = false,
                    faceDownState = FaceDownState.INACTIVE,
                    onAcceptFaceDownNotice = {},
                    onCopy = null,
                    onAddPrivacy = null,
                )
            }
        }

        settle()
        compose.onNodeWithText(pickerTitle).performClick()
        settle()
        compose.onNodeWithText("Evening").assertExists()
        // the editor's button and the picker's title
        assertEquals(2, compose.onAllNodesWithText(pickerTitle).fetchSemanticsNodes().size)

        // The restore must really dispose and rebuild the content, which needs the clock running.
        compose.mainClock.autoAdvance = true
        restore.emulateSavedInstanceStateRestore()
        settle()
        assertEquals("the content was rebuilt", 2, compositions)

        compose.onNodeWithText("Evening").assertExists()
        assertEquals(2, compose.onAllNodesWithText(pickerTitle).fetchSemanticsNodes().size)
    }
}
