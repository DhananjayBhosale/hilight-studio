package com.hilight.studio

import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Style's "Save preset" and "Import presets" dialogs keep what was typed or pasted when the
 * activity is rebuilt from saved state (a font size or language change, or the process killed in the
 * background). Both closed and dropped the text before.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class PresetDialogRestoreTest {
    @get:Rule val compose = createComposeRule()

    /** LED previews animate forever, so time is advanced by hand, as the shot harness does. */
    private fun settle(ms: Long = 1_000) {
        compose.mainClock.autoAdvance = false
        repeat((ms / 100).toInt()) {
            compose.mainClock.advanceTimeBy(100)
            shadowOf(Looper.getMainLooper()).idle()
        }
        compose.waitForIdle()
    }

    private fun showAndRestore(open: String, typed: String, kept: Boolean = true): Store {
        val store = Fixtures.freshStore()
        val restore = StateRestorationTester(compose)
        var compositions = 0
        restore.setContent {
            remember { compositions++ }
            MaterialTheme { Column(Modifier.verticalScroll(rememberScrollState())) { AmbientScreen(store) } }
        }
        settle()
        compose.onNodeWithText(open).performScrollTo().performClick()
        settle()
        compose.onNode(hasSetTextAction()).performTextInput(typed)
        settle()

        compose.mainClock.autoAdvance = true
        restore.emulateSavedInstanceStateRestore()
        settle()
        assertEquals("the content was rebuilt", 2, compositions)
        if (kept) compose.onNode(hasSetTextAction() and hasText(typed)).assertExists()
        else compose.onNode(hasSetTextAction() and hasText(typed)).assertDoesNotExist()
        return store
    }

    @Test
    fun `a half-named preset survives recreation`() {
        val store = showAndRestore(open = "Save", typed = "Evening")
        // the card's Save and the dialog's Save; the dialog's is the last one
        val saves = compose.onAllNodesWithText("Save")
        saves[saves.fetchSemanticsNodes().size - 1].performClick()
        settle()
        assertEquals(listOf("Evening"), store.presets.value.map { it.name })
    }

    @Test
    fun `pasted presets survive recreation`() {
        showAndRestore(open = "Import", typed = "[{\"name\":\"Pasted\",\"ambient\":{}}]")
        compose.onNodeWithText("Paste exported presets").assertExists()
    }

    /**
     * A paste far larger than any export is not put in saved state: saved as it is, it would go over
     * Android's ~1 MB binder limit and crash the app with TransactionTooLargeException when it goes to
     * the background. The dialog stays open, empty.
     */
    @Test
    fun `a paste too large for saved state is dropped on recreation, the dialog stays open`() {
        showAndRestore(open = "Import", typed = "x".repeat(60_000), kept = false)
        compose.onNodeWithText("Paste exported presets").assertExists()
    }

    /** The same for a name pasted into "Name this look" (single line, but a paste can be any length). */
    @Test
    fun `a name too large for saved state is dropped on recreation, the dialog stays open`() {
        showAndRestore(open = "Save", typed = "x".repeat(60_000), kept = false)
        compose.onNodeWithText("Name this look").assertExists()
    }
}
