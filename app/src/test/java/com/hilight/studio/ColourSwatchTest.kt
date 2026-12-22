package com.hilight.studio

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Colour circles are named radio buttons: TalkBack reads "Green, selected", and a tap picks the colour. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class ColourSwatchTest {
    @get:Rule val compose = createComposeRule()

    @Test fun swatchesAreNamedSelectableRadioButtons() {
        val green = PRESET_COLORS.first { colourNameRes(it) == R.string.colour_green }
        val blue = PRESET_COLORS.first { colourNameRes(it) == R.string.colour_blue }
        var picked = green
        compose.setContent { MaterialTheme { ColorPicker(green, { picked = it }) } }

        compose.onNodeWithContentDescription("Green").assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        compose.onNodeWithContentDescription("Blue").assertIsNotSelected().performClick()
        assertEquals(blue, picked)
    }
}
