package com.hilight.studio

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.hilight.studio.Fixtures.set
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The 30 s guard re-check pushes only when the guards changed since the output last saw them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class StoreGuardPushTest {

    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun newStore(): Store {
        Fixtures.resetSingleton()
        context.getSharedPreferences("hilight", Context.MODE_PRIVATE).edit().clear().commit()
        return Store.get(context).also { settleRootProbe(it) }
    }

    /**
     * The root presence check runs on its own thread, and its answer (root UNAVAILABLE, or ERROR where
     * there is no `sh`) pushes once. That push is ordinary start-up, not the tick under test. Whether
     * it landed inside the measured window depended on the host: on the Mac the probe usually lost
     * the race, on Windows it failed at once and won it. Let it finish and drop its callback (the
     * queued post reads the callback when it runs), so only the tick is measured.
     */
    private fun settleRootProbe(store: Store) {
        val checking = RootBackend::class.java.getDeclaredField("checkingPresence").apply { isAccessible = true }
        val deadline = System.currentTimeMillis() + 10_000
        while (checking.getBoolean(store.root) && System.currentTimeMillis() < deadline) Thread.sleep(10)
        check(!checking.getBoolean(store.root)) { "root probe did not finish" }
        store.root.onStateChanged = null
        Fixtures.pinNoRoot(store)
    }

    private fun Store.field(name: String): Any? =
        Store::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this)

    private fun Store.setField(name: String, value: Any?) =
        Store::class.java.getDeclaredField(name).apply { isAccessible = true }.set(this, value)

    @Test
    fun `the first re-check after start-up does not push when nothing changed`() {
        val store = newStore()
        val before = store.field("stateRevision")

        shadowOf(Looper.getMainLooper()).idle()          // runs the first pass of the 30 s tick

        assertEquals(before, store.field("stateRevision"))
        assertNull(store.field("coldDiscoveryPending"))
    }

    @Test
    fun `a push held behind a renderer fence is not re-sent on every re-check`() {
        val store = newStore()
        shadowOf(Looper.getMainLooper()).idle()
        store.setField("rootTransition", true)

        // a dimmed quiet window starting now changes the push key without any suppression
        val now = java.util.Calendar.getInstance()
        val nowMin = now.get(java.util.Calendar.HOUR_OF_DAY) * 60 + now.get(java.util.Calendar.MINUTE)
        store.set("_quietStart", (nowMin + 1439) % 1440)
        store.set("_quietEnd", (nowMin + 60) % 1440)
        store.set("_quietDim", true)
        store.set("_quietEnabled", true)

        store.refreshSuppression()
        assertNotNull("the change is held for the fence to replay", store.field("pendingHandoff"))

        store.setField("pendingHandoff", null)
        store.refreshSuppression()
        assertNull("unchanged guards do not push again", store.field("pendingHandoff"))
    }
}
