package com.hilight.studio

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Toggle rows are one switch: tapping the label flips it, the row is a single Role.Switch node that
 * carries the label, and a disabled row ignores taps. This is a behaviour change from the base, where
 * only the small switch took taps; it applies to Home's "Driving HiLight" master switch too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class ToggleRowTest {
    @get:Rule val compose = createComposeRule()

    private val isSwitch = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)

    @Test fun tappingTheLabelTogglesTheRow() {
        var checked by mutableStateOf(false)
        compose.setContent { MaterialTheme { ToggleRow("Quiet hours", checked) { checked = it } } }

        compose.onNodeWithText("Quiet hours").assertIsOff().performClick()
        compose.onNodeWithText("Quiet hours").assertIsOn()
        assertEquals(true, checked)
    }

    @Test fun rowIsOneSwitchNodeCarryingItsLabel() {
        compose.setContent { MaterialTheme { ToggleRow("Quiet hours", checked = true) {} } }

        val switches = compose.onAllNodes(isSwitch).fetchSemanticsNodes()
        assertEquals(1, switches.size)
        assertEquals(1, compose.onAllNodesWithText("Quiet hours").fetchSemanticsNodes().size)
        compose.onNode(isSwitch).assertIsOn()
        compose.onNodeWithText("Quiet hours").assertIsOn()   // the label is the switch node itself
    }

    @Test fun disabledRowIgnoresTaps() {
        var changes = 0
        compose.setContent { MaterialTheme { ToggleRow("Quiet hours", false, enabled = false) { changes++ } } }

        compose.onNodeWithText("Quiet hours").performClick()
        compose.onNodeWithText("Quiet hours").assertIsOff()
        assertEquals(0, changes)
    }

    @Test fun masterSwitchLabelTogglesToo() {
        var checked by mutableStateOf(false)
        compose.setContent {
            MaterialTheme { PixelToggleRow("Driving HiLight", "Auto-off in 22s", checked) { checked = it } }
        }

        compose.onNodeWithText("Driving HiLight").performClick()
        assertEquals(true, checked)
        assertEquals(1, compose.onAllNodes(isSwitch).fetchSemanticsNodes().size)
    }
}
