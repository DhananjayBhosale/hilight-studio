package com.hilight.studio

import android.content.Context
import android.graphics.Bitmap
import android.view.MotionEvent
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
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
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
import org.robolectric.shadows.ShadowDialog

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

    private fun open(monthly: Boolean = false, lifetime: Boolean = false) {
        prefs.edit().putBoolean("lifetime_supporter_owned", lifetime).putBoolean("monthly_supporter_active", monthly).commit()
        val state = SupportPromptState(context, compose.activity)
        // Google Play's answers, which never come in a unit test.
        state.set("ownershipKnown", true)
        state.set("purchaseStatus", Class.forName("com.hilight.studio.PurchaseStatus").enumConstants!!
            .first { it.toString() == "READY" })
        state.set("lifetimePrice", "₹499.00")
        state.set("monthlyPrice", "₹49.00")
        // The light animates without end; the test clock must not wait for it.
        compose.mainClock.autoAdvance = false
        runBlocking { state.offerAfterUpdateIfDue() }
        compose.setContent { HiLightTheme { state.Dialogs() } }
        compose.mainClock.advanceTimeBy(2_200) // the opening
    }

    @Suppress("UNCHECKED_CAST")
    private fun SupportPromptState.set(field: String, value: Any) {
        (SupportPromptState::class.java.getDeclaredField("$field\$delegate")
            .apply { isAccessible = true }.get(this) as MutableState<Any>).value = value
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
        open()
        assertNews()
        compose.onNodeWithText(context.getString(R.string.supporter_lifetime_name)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.supporter_monthly_name)).assertIsDisplayed()
        compose.onNodeWithText("₹499.00").assertIsDisplayed()
        compose.onNodeWithText("₹49.00").assertIsDisplayed()
        save("popup-new-update")
        compose.onNodeWithText(context.getString(R.string.supporter_maybe_later)).performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onAllNodesWithText(context.getString(R.string.whats_new_title)).assertCountEquals(0)
        assert(prefs.getInt("last_seen_version", 0) == BuildConfig.VERSION_CODE)
    }

    @Test fun `the light plays each line, and a tap plays it again`() {
        open()
        news.forEachIndexed { i, item ->
            compose.mainClock.advanceTimeBy(if (i == 0) 500 else news[i - 1].playMs)
            save("popup-playing-${i + 1}")
            compose.onNodeWithText(context.getString(item.text)).assertIsDisplayed()
        }
        compose.mainClock.advanceTimeBy(4_000)
        compose.onNodeWithText(context.getString(R.string.whats_new_low_battery)).performClick()
        compose.mainClock.advanceTimeBy(200)
        save("popup-replay")
    }

    @Test fun `a lifetime supporter wears the light ring in the support card`() {
        prefs.edit().putBoolean("lifetime_supporter_owned", true).commit()
        val state = SupportPromptState(context, compose.activity)
        compose.setContent { HiLightTheme { state.Content() } }
        compose.onNodeWithText(context.getString(R.string.supporter_lifetime_name)).assertIsDisplayed()
        System.getenv("HILIGHT_SHOTS")?.let { dir ->
            val image = compose.onRoot().captureToImage().asAndroidBitmap()
            File(dir, "support-card-ring.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.5f)
    fun `a small screen with large text still reaches Maybe later`() {
        open()
        save("popup-small-large-text")
        // The light keeps the clock stopped, so a drag stands in for performScrollTo.
        repeat(3) {
            compose.onNode(hasScrollAction()).performTouchInput { swipeUp() }
            compose.mainClock.advanceTimeBy(1_000)
        }
        compose.onNodeWithText(context.getString(R.string.supporter_maybe_later)).assertIsDisplayed()
        save("popup-small-large-text-end")
    }

    @Test fun `a monthly supporter sees the news without being asked to pay`() {
        open(monthly = true)
        assertNews()
        compose.onAllNodesWithText(context.getString(R.string.supporter_lifetime_name)).assertCountEquals(0)
        compose.onAllNodesWithText(context.getString(R.string.supporter_monthly_name)).assertCountEquals(0)
        compose.onNodeWithText(context.getString(R.string.supporter_badge_body)).assertIsDisplayed()
        save("popup-new-update-supporter")
    }

    @Test fun `a lifetime supporter gets a thank-you of their own, once`() {
        open(lifetime = true)
        compose.onNodeWithText(context.getString(R.string.supporter_badge_body)).assertIsDisplayed()
        listOf(R.string.whats_new_title, R.string.supporter_lifetime_name, R.string.supporter_monthly_name)
            .forEach { compose.onAllNodesWithText(context.getString(it)).assertCountEquals(0) }
        compose.mainClock.advanceTimeBy(500)
        save("popup-lifetime")
        compose.onNodeWithText(context.getString(R.string.common_close)).performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onAllNodesWithText(context.getString(R.string.supporter_badge_body)).assertCountEquals(0)
        assert(prefs.getInt("last_seen_version", 0) == BuildConfig.VERSION_CODE)
    }

    @Test fun `the news is a small card, and a tap beside it closes it`() {
        open()
        assertSmallAndClosedByATapBeside()
    }

    @Test fun `the thank-you is a small card, and a tap beside it closes it`() {
        open(lifetime = true)
        assertSmallAndClosedByATapBeside()
    }

    private fun assertSmallAndClosedByATapBeside() {
        val card = compose.onNode(isDialog()).fetchSemanticsNode().size
        val density = context.resources.displayMetrics.density
        assert(card.width <= 320 * density && card.height <= 560 * density) {
            "${card.width / density} x ${card.height / density} dp"
        }
        val dialog = ShadowDialog.getLatestDialog()
        val decor = dialog.window!!.decorView
        // 6 dp left of the card, halfway down.
        val x = (decor.width - card.width) / 2f - 6 * density
        listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach {
            dialog.onTouchEvent(MotionEvent.obtain(0, 0, it, x, decor.height / 2f, 0))
        }
        compose.mainClock.advanceTimeBy(500)
        compose.onAllNodes(isDialog()).assertCountEquals(0)
        assert(prefs.getInt("last_seen_version", 0) == BuildConfig.VERSION_CODE)
    }

    @Test
    @Config(qualifiers = "ja-w411dp-h914dp-xxhdpi")
    fun `the news fits in Japanese`() {
        open()
        assertNews()
        save("popup-new-update-ja")
    }
}
