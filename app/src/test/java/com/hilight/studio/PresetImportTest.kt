package com.hilight.studio

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.hilight.studio.Fixtures.set
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A pasted preset that can't be saved must not replace a saved look, in memory or on disk. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class PresetImportTest {

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var store: Store

    @Before
    fun setUp() {
        Fixtures.resetSingleton()
        context.getSharedPreferences("hilight", Context.MODE_PRIVATE).edit().clear().commit()
        store = Store.get(context)
        shadowOf(Looper.getMainLooper()).idle()
        store.root.onStateChanged = null
        Fixtures.pinNoRoot(store)
        store.set("_ambient", Ambient(pattern = Pattern.SOLID, color = 0xFF0000FF.toInt()))
        store.savePreset("Desk")
    }

    private fun reloaded(): List<Preset> {
        Fixtures.resetSingleton()
        return Store.get(context).presets.value
    }

    @Test
    fun `a look with an absurd brightness is kept beside the saved one, at a brightness that can be saved`() {
        val before = store.presets.value
        val result = store.importPresets("""{"v":1,"presets":[{"name":"Desk","ambient":{"pattern":"solid","brightness":1e100}}]}""")
        assertEquals(1, result)
        assertEquals(before + Preset("Desk (2)", Ambient(pattern = Pattern.SOLID, brightness = 1f)), store.presets.value)
        assertEquals(store.presets.value, reloaded())
    }

    @Test
    fun `a paste with one broken look imports none of it`() {
        val before = store.presets.value
        val result = store.importPresets("""{"v":1,"presets":[{"name":"Night","ambient":{"pattern":"solid","brightness":0.4}},{"name":"Desk","ambient":{"pattern":"random","randomSaturation":"NaN"}}]}""")
        assertNull(result)
        assertEquals(before, store.presets.value)
        assertEquals(before, reloaded())
    }

    @Test
    fun `an unreadable entry is still skipped and the readable ones imported`() {
        val result = store.importPresets("""{"v":1,"presets":[{"name":"Broken"},{"name":"Night","ambient":{"pattern":"solid","brightness":0.4}}]}""")
        assertEquals(1, result)
        assertEquals(listOf("Desk", "Night"), store.presets.value.map { it.name })
        assertEquals(listOf("Desk", "Night"), reloaded().map { it.name })
    }
}
