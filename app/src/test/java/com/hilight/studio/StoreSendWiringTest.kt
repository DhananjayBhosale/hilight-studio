package com.hilight.studio

import android.content.Context
import android.os.Looper
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import com.hilight.studio.Fixtures.mainStyleAllowed
import com.hilight.studio.Fixtures.set
import org.json.JSONObject
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * What a real [Store] writes to a live renderer on the adb bridge: holds and Tests while the main
 * style is held back by "only while the screen is off", or while the main switch is off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class StoreSendWiringTest {

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var store: Store

    @Before
    fun setUp() {
        Fixtures.resetSingleton()
        context.getSharedPreferences("hilight", Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(context.getSystemService(PowerManager::class.java)).setIsInteractive(true)
        Bridge.ensureFiles(context)
        LiveAdbHeartbeat.write(context)
        store = Store.get(context)
        shadowOf(Looper.getMainLooper()).idle()
        store.root.onStateChanged = null      // the root probe's answer is not under test
        Fixtures.pinNoRoot(store)
        store.set("_ambient", Ambient(pattern = Pattern.SOLID, color = 0xFF0000FF.toInt()))
        store.set("_screenOffOnly", true)
        store.set("_enabled", true)
        LiveAdbHeartbeat.write(context)
        store.pushCurrent(arm = false)        // first contact with the helper: the driving renderer
        shadowOf(Looper.getMainLooper()).idle()
        LiveAdbHeartbeat.write(context)
    }

    private fun document(): JSONObject = Fixtures.bridgeDocument(context)

    @Test
    fun `a While-open hold stays dark under screen-off-only`() {
        store.setForegroundOverride("com.example.chat", AppRule(pkg = "com.example.chat", label = "Chat", trigger = Trigger.FOREGROUND))
        assertFalse("as the setting's own warning says", document().getBoolean("enabled"))
    }

    @Test
    fun `the always-on look alone stays dark with the screen on`() {
        store.pushCurrent(arm = true)

        val doc = document()
        assertFalse(doc.getBoolean("enabled"))
    }

    @Test
    fun `a preview lights through screen-off-only and leaves no always-on look behind`() {
        store.preview(Pattern.PULSE, 0xFFFF0000.toInt(), 800, 1f)

        val doc = document()
        assertTrue(doc.getBoolean("enabled"))
        assertEquals("preview", doc.getJSONObject("alert").getString("source"))
        assertFalse(doc.mainStyleAllowed)
        assertFalse(doc.getBoolean("arm"))
    }

    @Test
    fun `with the main switch off a Test lights only the test`() {
        store.set("_screenOffOnly", false)
        store.set("_enabled", false)
        store.set("_privacyRules", listOf(PrivacyRule(PrivacyActivity.CAMERA, color = -1)))
        store.preview(Pattern.PULSE, 0xFFFF0000.toInt(), 800, 1f)

        val doc = document()
        assertTrue(doc.getBoolean("enabled"))
        assertEquals("preview", doc.getJSONObject("alert").getString("source"))
        assertFalse("the always-on look stays off", doc.mainStyleAllowed)
        assertFalse("no auto-off window is armed", doc.getBoolean("arm"))
        assertFalse("the camera/mic light stays off", doc.getBoolean("privacyOutputEnabled"))
    }

    @Test
    fun `with the main switch off a routine re-push does not cut a Test short`() {
        store.set("_screenOffOnly", false)
        store.set("_enabled", false)
        store.preview(Pattern.PULSE, 0xFFFF0000.toInt(), 800, 1f)
        assertTrue(document().getBoolean("enabled"))
        // What root.onStateChanged does for every unchanged "no su" probe (about every 6 s).
        LiveAdbHeartbeat.write(context)
        store.pushCurrent(arm = false)
        assertTrue("a routine re-push must not cut the Test short", document().getBoolean("enabled"))
        assertEquals("preview", document().getJSONObject("alert").getString("source"))

        // When the Test ends, nothing is left lit.
        store.stopPreview()
        assertFalse(document().getBoolean("enabled"))
    }

    @Test
    fun `with the main switch off a Test that runs out leaves nothing lit`() {
        store.set("_screenOffOnly", false)
        store.set("_enabled", false)
        store.preview(Pattern.PULSE, 0xFFFF0000.toInt(), 800, 1f, durationMs = 2_000)
        assertTrue(document().getBoolean("enabled"))
        LiveAdbHeartbeat.write(context)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_500))   // the expiry runs 150 ms after the duration

        val doc = document()
        assertFalse("the Test's own timer ends it dark", doc.getBoolean("enabled"))
        assertFalse(doc.getBoolean("arm"))
    }

    @Test
    fun `turning the main switch on during a Test keeps the Test and brings back the look`() {
        store.set("_screenOffOnly", false)
        store.set("_enabled", false)
        store.preview(Pattern.PULSE, 0xFFFF0000.toInt(), 800, 1f)
        assertFalse(document().mainStyleAllowed)
        LiveAdbHeartbeat.write(context)
        store.setEnabled(true)
        shadowOf(Looper.getMainLooper()).idle()

        val doc = document()
        assertTrue(doc.getBoolean("enabled"))
        assertEquals("the Test keeps playing", "preview", doc.getJSONObject("alert").getString("source"))
        assertTrue("the always-on look is back underneath", doc.mainStyleAllowed)
    }

    @Test
    fun `a face-up Test stops when Battery Saver starts during it`() {
        store.set("_screenOffOnly", false)
        store.set("_faceDownOnly", true)
        store.set("_saverGuard", true)
        store.preview(Pattern.PULSE, 0xFFFF0000.toInt(), 800, 1f)
        assertTrue(document().getBoolean("enabled"))
        shadowOf(context.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(true)
        store.refreshSuppression()
        assertFalse("Battery Saver must stop the Test", document().getBoolean("enabled"))
    }
}
