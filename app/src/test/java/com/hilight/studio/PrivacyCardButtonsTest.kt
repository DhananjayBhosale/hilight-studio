package com.hilight.studio

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A microphone or camera rule card's Edit, Test and Delete buttons stay readable at the largest font
 * scale on a 360 dp phone, as the app rule cards' already do. They were ellipsized to "E…", "T…" and
 * "Del…", which says nothing about what the buttons do.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w411dp-h914dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PrivacyCardButtonsTest {
    @get:Rule val compose = createComposeRule()

    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun layoutOf(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
        return results.first()
    }

    @Test
    fun `edit test and delete are not cut short at the largest font scale`() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                HiLightTheme(dynamicColor = false) {
                    // a 360 dp phone less the tab's page padding
                    Box(Modifier.width(328.dp)) {
                        LazyColumn {
                            privacyRules(
                                rules = listOf(PrivacyRule.default(PrivacyActivity.CAMERA, "com.example.camera", "Instagram")),
                                isTesting = { false }, onAdd = {}, onToggle = {}, onEdit = {}, onTest = {}, onDelete = {},
                            )
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(500)
        for (label in listOf(R.string.common_edit, R.string.common_test, R.string.common_delete).map(context::getString)) {
            assertFalse("\"$label\" is ellipsized", layoutOf(label).isLineEllipsized(0))
        }
    }
}
