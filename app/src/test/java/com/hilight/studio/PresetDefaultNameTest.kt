package com.hilight.studio

import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Saving a look with an empty name picks the next free number. After a delete, the count alone
 * pointed at a name still in use, and the save silently replaced that preset.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class PresetDefaultNameTest {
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

    /** Saves [saved], deletes [deleted], then saves an unnamed look through the dialog. */
    private fun saveUnnamed(
        save: String,
        saved: List<String>,
        deleted: List<String> = emptyList(),
    ): List<String> {
        val store = Fixtures.freshStore()
        saved.forEach(store::savePreset)
        deleted.forEach { name -> store.deletePreset(store.presets.value.first { it.name == name }) }
        compose.setContent {
            MaterialTheme { Column(Modifier.verticalScroll(rememberScrollState())) { AmbientScreen(store) } }
        }
        settle()
        compose.onAllNodesWithText(save)[0].performScrollTo().performClick()
        settle()
        // the card's Save and the dialog's Save; the dialog's is the last one
        val saves = compose.onAllNodesWithText(save)
        saves[saves.fetchSemanticsNodes().size - 1].performClick()
        settle()
        return store.presets.value.map { it.name }.sorted()
    }

    private fun numbered(prefix: String, vararg n: Int) = n.map { "$prefix $it" }

    @Test
    fun `the first unnamed look is number one`() {
        assertEquals(listOf("Preset 1"), saveUnnamed("Save", saved = emptyList()))
    }

    @Test
    fun `an unnamed look after a delete gets the next free number`() {
        assertEquals(
            numbered("Preset", 1, 2),
            saveUnnamed("Save", saved = numbered("Preset", 1, 2), deleted = numbered("Preset", 1)),
        )
    }

    @Test
    fun `an unnamed look skips every number in use`() {
        assertEquals(
            numbered("Preset", 1, 3, 4),
            saveUnnamed("Save", saved = numbered("Preset", 1, 2, 3, 4), deleted = numbered("Preset", 1, 2)),
        )
    }

    @Test
    @Config(qualifiers = "ja")
    fun `an unnamed look after a delete gets the next free number in Japanese`() {
        assertEquals(
            numbered("プリセット", 1, 2),
            saveUnnamed("保存", saved = numbered("プリセット", 1, 2), deleted = numbered("プリセット", 1)),
        )
    }
}
