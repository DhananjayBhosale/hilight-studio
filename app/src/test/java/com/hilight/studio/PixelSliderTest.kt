package com.hilight.studio

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Sliders are named and voiced: TalkBack reads "Brightness, 60%" and "Hue, 240°", not an unnamed slider. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class PixelSliderTest {
    @get:Rule val compose = createComposeRule()

    private fun slider(name: String, state: String) =
        SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(name))
            .and(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state))

    @Test fun pixelSliderCarriesItsLabelAndValue() {
        compose.setContent {
            MaterialTheme { PixelSlider("Brightness", 0.6f, 0f..1f, {}) { "${(it * 100).toInt()}%" } }
        }
        compose.onNode(slider("Brightness", "60%")).assertExists()
    }

    @Test fun hueSliderIsNamedAndReadsDegrees() {
        compose.setContent {
            MaterialTheme { ColorPicker(android.graphics.Color.BLUE, {}) }
        }
        compose.onNode(slider("Hue", "240°")).assertExists()
    }

    @Test fun timesAboveTenSecondsRound() {
        var text = ""
        compose.setContent { MaterialTheme { text = formatDuration(10_900) } }
        compose.waitForIdle()
        assertEquals("11s", text)
    }
}
