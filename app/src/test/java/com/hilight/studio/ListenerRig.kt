package com.hilight.studio

import android.app.NotificationManager
import android.content.Context
import android.os.Looper
import android.os.PowerManager
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import com.hilight.studio.Fixtures.set
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/** The real [NotificationTrigger] on a real [Store] with a live helper, for one Robolectric test. */
internal class ListenerRig(vararg rules: AppRule) {
    val context: Context = ApplicationProvider.getApplicationContext()
    val store: Store = Fixtures.freshStore()
    val service: NotificationTrigger
    private val shade = linkedMapOf<Int, StatusBarNotification>()

    init {
        Bridge.ensureFiles(context)
        LiveAdbHeartbeat.write(context)
        store.root.onStateChanged = null
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationPolicyAccessGranted(true)
        screenOn(false)
        store.set("_enabled", true)
        store.set("_rules", rules.toList())
        service = Robolectric.buildService(NotificationTrigger::class.java).create().get()
        filter(NotificationManager.INTERRUPTION_FILTER_ALL)
        service.onListenerConnected()
        idle()
    }

    fun idle(ms: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    fun screenOn(on: Boolean) = shadowOf(context.getSystemService(PowerManager::class.java)).setIsInteractive(on)

    fun filter(filter: Int) {
        context.getSystemService(NotificationManager::class.java).setInterruptionFilter(filter)
        service.requestInterruptionFilter(filter)
        service.onInterruptionFilterChanged(filter)
        idle()
    }

    fun post(
        id: Int, pkg: String, text: String, postTime: Long, alertOnce: Boolean = false, ongoing: Boolean = false,
    ) {
        val n = NotificationCompat.Builder(context, "test").setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Title").setContentText(text).setOnlyAlertOnce(alertOnce).setOngoing(ongoing).build()
        val sbn = StatusBarNotification(pkg, pkg, id, null, 10123, 0, 0, n, android.os.Process.myUserHandle(), postTime)
        drop(id)
        shadowOf(service).addActiveNotification(sbn)
        shade[id] = sbn
        service.onNotificationPosted(sbn)
        idle()
    }

    /** Takes [id] out of the shade without telling the listener, as while it is not bound. */
    fun drop(id: Int) {
        shade.remove(id)?.let { service.cancelNotification(it.key) }
    }

    fun rebind() {
        service.onListenerDisconnected()
        service.onListenerConnected()
        idle()
    }

    val flashing: String? get() = field("activeAlertRuleId") as String?
    val alertOwner: String? get() = field("activeAlertOwner") as String?

    private fun field(name: String): Any? =
        Store::class.java.getDeclaredField(name).apply { isAccessible = true }.get(store)
}
