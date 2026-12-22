package com.hilight.studio

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** One damaged saved value falls back to its default; the app starts and keeps the rest. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class DamagedPreferencesTest {
    private val prefs get() = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences("hilight", Context.MODE_PRIVATE)

    private fun storeWith(write: android.content.SharedPreferences.Editor.() -> Unit): Store {
        Fixtures.resetSingleton()
        prefs.edit().clear().apply(write).commit()
        return Store.get(ApplicationProvider.getApplicationContext()).also(Fixtures::pinNoRoot)
    }

    @Test fun `values of the wrong type fall back one by one`() {
        val store = storeWith {
            putString("ambientTimeoutMs", "30000"); putBoolean("rules", true); putInt("enabled", 1)
            putString("signals.chargingColor", "blue"); putBoolean("signals.callPattern", true)
            putInt("transport", 3); putString("manualBlackClearRequestId", "7")
            putInt("quietStart", 100); putInt("signals.fullPercent", 80)
        }
        assertEquals(Limits.AMBIENT_DEFAULT_MS, store.ambientTimeoutMs.value)
        assertTrue(store.rules.value.isEmpty())
        assertEquals(false, store.enabled.value)
        assertEquals(100, store.quietStart.value)
        assertEquals(80, store.deviceSignals.settings.value.fullPercent)
    }

    @Test fun `numbers out of range are brought back into it`() {
        val store = storeWith { putInt("ambientTimeoutMs", -5); putInt("batteryMinPct", 900) }
        assertTrue(store.ambientTimeoutMs.value in 5_000..Limits.AMBIENT_MAX_MS)
        assertEquals(Limits.BATTERY_MAX_PCT, store.batteryMinPct.value)
    }

    @Test fun `a rule with an impossible brightness can still be saved`() {
        val rule = AppRule("com.example.mail", "Mail", look = Ambient(), stableId = "r").toPrefsJson()
            .put("brightness", 1e40)
        rule.getJSONObject("look").put("randomSaturation", 1e40)
        val store = storeWith { putString("rules", JSONArray().put(rule).toString()) }
        store.upsertRule(store.rules.value.single().copy(label = "Post"))
        assertEquals("Post", JSONArray(prefs.getString("rules", null)).getJSONObject(0).getString("label"))
    }
}
