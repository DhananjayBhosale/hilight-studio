package com.hilight.studio

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The camera/microphone editor's saved state (activity recreated or process killed) round-trips. */
class PrivacyRuleSaveTest {

    private val draft = PrivacyRule(
        activity = PrivacyActivity.CAMERA,
        pkg = "com.example.video",
        appLabel = "Video",
        enabled = false,
        pattern = Pattern.GRADIENT,
        color = 0xFF123456.toInt(),
        secondColor = 0xFF654321.toInt(),
        lightMs = 45_000,
        cooldownMs = 3_000,
        speedMs = 1_200,
        brightness = 0.4f,
    )

    private val scope = SaverScope { true }

    @Test
    fun `an unsaved draft comes back with every field the editor can change`() {
        assertEquals(draft, decodePrivacyRule(encodePrivacyRule(draft)))
    }

    @Test
    fun `the open editor comes back with its rule, and stays closed when none was open`() {
        with(OpenPrivacyRuleSaver) {
            assertEquals(draft, restore(scope.save(draft)!!))
            assertNull(scope.save(null))
        }
    }

    @Test
    fun `saved text that is not a rule this app can read leaves the editor closed instead of crashing`() {
        assertNull(decodePrivacyRule("not json"))
        assertNull(decodePrivacyRule("{\"activity\":\"CAMERA\"}"))
        with(OpenPrivacyRuleSaver) { assertNull(restore("{")) }
    }
}
