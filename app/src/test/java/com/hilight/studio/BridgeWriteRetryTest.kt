package com.hilight.studio

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration

/** A state document the storage refused is written again, so Off is not lost. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class BridgeWriteRetryTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val blocker get() = File(Bridge.stateFile(context).path + ".tmp")

    @Before fun ready() = Bridge.ensureFiles(context)
    @After fun unblock() { blocker.deleteRecursively() }

    /** A folder where the scratch file belongs makes every write fail. */
    private fun block() { check(File(blocker, "x").mkdirs()) }
    private fun document(name: String) = JSONObject().put("enabled", false).put("name", name).toString()
    private fun written() = Fixtures.bridgeDocument(context).optString("name")
    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @Test fun `a failed write is repeated once storage works again`() {
        Bridge.writeState(context, document("on"))
        assertEquals("on", written())
        block()
        Bridge.writeState(context, document("off"))
        assertEquals("on", written())
        repeat(3) { pass(5_000); assertEquals("on", written()) }
        unblock()
        pass(60_000)
        assertEquals("off", written())
    }

    @Test fun `an old failed write never replaces a newer document`() {
        block()
        Bridge.writeState(context, document("old"))
        written()
        unblock()
        Bridge.writeState(context, document("new"))
        assertEquals("new", written())
        repeat(5) { pass(30_000); assertEquals("new", written()) }
    }
}
