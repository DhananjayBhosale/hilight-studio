package com.hilight.studio

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.MutableState
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The pop-up on the first open after an update: the news for everyone, support for non-supporters. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w411dp-h914dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WhatsNewDialogTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = context.getSharedPreferences("play_support", Context.MODE_PRIVATE)

    @Before fun updatedFromThePreviousVersion() {
        prefs.edit().clear().putInt("last_seen_version", BuildConfig.VERSION_CODE - 1).commit()
    }

    private fun open(supporter: Boolean) {
        prefs.edit().putBoolean("lifetime_supporter_owned", supporter).commit()
        val state = SupportPromptState(context, compose.activity)
        // Google Play's answer, which never comes in a unit test.
        @Suppress("UNCHECKED_CAST")
        (SupportPromptState::class.java.getDeclaredField("ownershipKnown\$delegate")
            .apply { isAccessible = true }.get(state) as MutableState<Boolean>).value = true
        // The LED row animates without end; the test clock must not wait for it.
        compose.mainClock.autoAdvance = false
        runBlocking { state.offerAfterUpdateIfDue() }
        compose.setContent { HiLightTheme { state.Dialogs() } }
        compose.mainClock.advanceTimeBy(500)
    }

    private fun save(name: String) {
        val dir = System.getenv("HILIGHT_SHOTS") ?: return
        val image = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun assertNews() {
        listOf(
            R.string.whats_new_title, R.string.whats_new_low_battery, R.string.whats_new_inspector,
            R.string.whats_new_motion, R.string.whats_new_quality,
        ).forEach { compose.onNodeWithText(context.getString(it)).assertIsDisplayed() }
    }

    @Test fun `an update shows the news with both support choices, once`() {
        open(supporter = false)
        assertNews()
        compose.onNodeWithText(context.getString(R.string.supporter_lifetime)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.supporter_monthly)).assertIsDisplayed()
        save("popup-new-update")
        compose.onNodeWithText(context.getString(R.string.supporter_maybe_later)).performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onAllNodesWithText(context.getString(R.string.whats_new_title)).assertCountEquals(0)
        assert(prefs.getInt("last_seen_version", 0) == BuildConfig.VERSION_CODE)
    }

    @Test fun `a supporter sees the news without being asked to pay`() {
        open(supporter = true)
        assertNews()
        compose.onAllNodesWithText(context.getString(R.string.supporter_lifetime)).assertCountEquals(0)
        compose.onAllNodesWithText(context.getString(R.string.supporter_monthly)).assertCountEquals(0)
        compose.onNodeWithText(context.getString(R.string.supporter_badge_body)).assertIsDisplayed()
        save("popup-new-update-supporter")
    }

    @Test
    @Config(qualifiers = "ja-w411dp-h914dp-xxhdpi")
    fun `the news fits in Japanese`() {
        open(supporter = false)
        assertNews()
        save("popup-new-update-ja")
    }
}
