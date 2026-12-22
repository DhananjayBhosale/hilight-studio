package com.hilight.studio

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.robolectric.Shadows

/** A [Store] in a chosen state for Robolectric tests: Store is a process singleton with private flows. */
object Fixtures {

    fun freshStore(): Store {
        resetSingleton()
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("hilight", Context.MODE_PRIVATE).edit().clear().commit()
        val store = Store.get(context)
        // Let the constructor's posted backend callbacks run now, before any state is set.
        repeat(3) { Shadows.shadowOf(Looper.getMainLooper()).idle() }
        pinNoRoot(store)
        return store
    }

    /**
     * Makes [store] a phone without root. The presence check runs `su` lookup on its own thread, and
     * the computer running the tests has one, so wait for its answer before replacing it.
     */
    fun pinNoRoot(store: Store) {
        val checking = RootBackend::class.java.getDeclaredField("checkingPresence").apply { isAccessible = true }
        val giveUp = System.nanoTime() + 5_000_000_000
        while (checking.getBoolean(store.root) && System.nanoTime() < giveUp) Thread.sleep(2)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        store.root.set("_state", RootBackend.State.UNAVAILABLE)
    }

    fun resetSingleton() {
        val f = Store::class.java.getDeclaredField("instance")
        f.isAccessible = true
        f.set(null, null)
        // Bridge keeps the last heartbeat too; the next test starts its clock again from zero.
        Bridge::class.java.getDeclaredField("lastRaw").apply { isAccessible = true }.set(Bridge, null)
        Bridge.forgetStatusInstance(LiveAdbHeartbeat.INSTANCE)
    }

    /** The document last sent to the file bridge, once its background write has finished. */
    fun bridgeDocument(context: Context): JSONObject {
        val lanes = LatestWinsQueue::class.java.getDeclaredField("lanes").apply { isAccessible = true }
            .get(LatestWinsQueue.pushes) as Map<*, *>
        val giveUp = System.nanoTime() + 5_000_000_000
        while (synchronized(lanes) { lanes.isNotEmpty() }) {
            check(System.nanoTime() < giveUp) { "the bridge write never finished" }
            Thread.sleep(2)
        }
        return JSONObject(Bridge.stateFile(context).readText())
    }

    /** Whether [this] document lets the main style light under the top layer or after it. */
    val JSONObject.mainStyleAllowed: Boolean
        get() = getBoolean("enabled") && getJSONObject("ambientWindow").getLong("until") > 0L

    /** Sets the private state flow called [name], here or in a superclass. */
    @Suppress("UNCHECKED_CAST")
    fun <T> Any.set(name: String, value: T) {
        val field = generateSequence<Class<*>>(javaClass) { it.superclass }
            .firstNotNullOf { c -> runCatching { c.getDeclaredField(name) }.getOrNull() }
        field.isAccessible = true
        (field.get(this) as MutableStateFlow<T>).value = value
    }

    /** An app rule, a chat rule and a text rule. */
    fun rules(): List<AppRule> = listOf(
        AppRule("com.whatsapp", "WhatsApp", pattern = Pattern.PULSE, color = 0xFF00E676.toInt(), stableId = "r1"),
        AppRule(
            "com.whatsapp", "WhatsApp", pattern = Pattern.HEARTBEAT, color = 0xFFFF1744.toInt(),
            conversationKey = "family", conversationName = "Family", stableId = "r2",
        ),
        AppRule(
            "com.google.android.gm", "Gmail", pattern = Pattern.BLINK, color = 0xFFFF9100.toInt(),
            keyword = "invoice", onlyWhenScreenOff = true, stableId = "r3",
        ),
    )
}
