package com.hilight.studio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Quick Settings tile watches the store once, and only while it lives. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class TileScopeTest {
    private fun HiLightTile.scope() = HiLightTile::class.java.getDeclaredField("scope")
        .apply { isAccessible = true }.get(this) as CoroutineScope

    @Test fun `a second start ends the first watch, and destroying the tile ends the last`() {
        Fixtures.freshStore()
        val controller = Robolectric.buildService(HiLightTile::class.java).create()
        val tile = controller.get()
        tile.onStartListening()
        val first = tile.scope()
        tile.onStartListening()
        val second = tile.scope()
        assertFalse(first.isActive)
        assertTrue(second.isActive)
        // Robolectric cannot run a tile's own Service.onDestroy; the clean-up comes before that call.
        runCatching { controller.destroy() }
        assertFalse(second.isActive)
    }
}
