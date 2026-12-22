package com.hilight.studio

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import com.hilight.studio.Fixtures.set
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Each rule card's title is a heading, so TalkBack users can jump from card to card. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w411dp-h2400dp")
class RuleCardHeadingTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `app and chat rule titles are headings`() {
        val store = Fixtures.freshStore()
        store.set("_rules", Fixtures.rules())
        compose.mainClock.autoAdvance = false    // the LED previews animate forever
        compose.setContent {
            HiLightTheme(dynamicColor = false) {
                AppRulesScreen(store)
            }
        }
        compose.mainClock.advanceTimeBy(500)
        compose.onNode(hasText("Family") and isHeading(), useUnmergedTree = true).assertExists()
        compose.onNode(hasText("Gmail") and isHeading(), useUnmergedTree = true).assertExists()
    }
}
