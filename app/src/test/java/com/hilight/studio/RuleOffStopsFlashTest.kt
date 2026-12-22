package com.hilight.studio

import android.content.Context
import android.os.Looper
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import com.hilight.studio.Fixtures.set
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Turning a rule off, or deleting it, stops the flash it is playing right now, the way the master
 * switch and every device-signal switch already do. Editing it in any other way leaves the flash be.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class RuleOffStopsFlashTest {

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var store: Store
    private val rule = AppRule(
        pkg = "com.example.chat", label = "Chat", stableId = "chat-rule", durationMs = 30_000,
    )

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
        store.set("_enabled", true)
        store.set("_respectDnd", false)
        store.set("_rules", listOf(rule))
        LiveAdbHeartbeat.write(context)
        store.pushCurrent(arm = false)
        shadowOf(Looper.getMainLooper()).idle()
        LiveAdbHeartbeat.write(context)
    }

    private fun flashing(): Boolean =
        Fixtures.bridgeDocument(context).let { it.getBoolean("enabled") && it.has("alert") }

    private fun fire() {
        store.fireAlert(rule, owner = "notification:k1")
        assertTrue("the rule's flash is playing", flashing())
        LiveAdbHeartbeat.write(context)
    }

    @Test
    fun `switching the rule off stops its flash`() {
        fire()
        store.upsertRule(rule.copy(enabled = false), replacing = rule)
        assertFalse(flashing())
    }

    @Test
    fun `deleting the rule stops its flash`() {
        fire()
        store.removeRule(rule)
        assertFalse(flashing())
    }

    @Test
    fun `changing the rule's colour leaves its flash playing`() {
        fire()
        store.upsertRule(rule.copy(color = 0xFFFF0000.toInt()), replacing = rule)
        assertTrue(flashing())
    }

    @Test
    fun `switching another rule off leaves the flash playing`() {
        val other = AppRule(pkg = "com.example.mail", label = "Mail", stableId = "mail-rule")
        store.set("_rules", listOf(rule, other))
        fire()
        store.upsertRule(other.copy(enabled = false), replacing = other)
        assertTrue(flashing())
    }
}
