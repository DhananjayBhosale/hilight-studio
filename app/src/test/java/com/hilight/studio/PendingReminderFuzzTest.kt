package com.hilight.studio

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import com.hilight.studio.Fixtures.set
import org.json.JSONObject
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.random.Random

/**
 * Seeded property fuzz of "repeat while pending" reminders through the real listener and store.
 *
 * Random repeating and plain rules, notifications posted, updated and dismissed, the screen going off
 * and on, unlocks, Do Not Disturb and quiet hours, with time advanced in quarter-second steps. Every
 * reminder pulse is checked against what the CHANGELOG and the rule editor promise:
 *  - it is for a notification still on screen, posted while the phone was locked and not since
 *    unlocked, whose rule asks for reminders;
 *  - only the newest pending notification reminds;
 *  - pulses for one notification are at least the rule's interval apart (no catch-up bursts);
 *  - Do Not Disturb (when respected) and quiet hours hold it dark;
 *  - and, the other way round, a pending notification that is due does get its pulse.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class PendingReminderFuzzTest {

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var store: Store
    private val seed = fuzzSetting("seed")?.toLongOrNull() ?: 20261211L
    private val streams = fuzzSetting("streams")?.toIntOrNull() ?: 12

    @Before
    fun setUp() {
        Fixtures.resetSingleton()
        context.getSharedPreferences("hilight", Context.MODE_PRIVATE).edit().clear().commit()
        Bridge.ensureFiles(context)
        LiveAdbHeartbeat.write(context)
        store = Store.get(context)
        idle()
        store.root.onStateChanged = null
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationPolicyAccessGranted(true)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun field(name: String): Any? =
        Store::class.java.getDeclaredField(name).apply { isAccessible = true }.get(store)

    private class Pending(val key: String, val rule: AppRule, var lastAtMs: Long)

    private var pulses = 0
    private var livenessChecks = 0

    @Test
    fun `reminders keep their promises`() {
        println("PendingReminderFuzzTest seed=$seed streams=$streams")
        val problems = mutableListOf<String>()
        val first = fuzzSetting("first")?.toIntOrNull() ?: 0
        for (stream in first until first + streams) {
            runStream(seed + stream, stream, problems)
            if (problems.size >= 30) break
        }
        println("PendingReminderFuzzTest pulses=$pulses livenessChecks=$livenessChecks")
        // A run that never reminded would prove nothing.
        if (pulses == 0 || livenessChecks == 0) problems += "no reminders exercised (pulses=$pulses, liveness checks=$livenessChecks)"
        if (problems.isNotEmpty()) fail("${problems.size} problem(s):\n" + problems.take(30).joinToString("\n\n"))
    }

    private fun runStream(streamSeed: Long, stream: Int, out: MutableList<String>) {
        val random = Random(streamSeed)
        fun chance(p: Int) = random.nextInt(100) < p
        val controller = Robolectric.buildService(NotificationTrigger::class.java).create()
        val service = controller.get()
        val shadow = shadowOf(service)
        val power = shadowOf(context.getSystemService(PowerManager::class.java))
        val keyguard = shadowOf(context.getSystemService(KeyguardManager::class.java))

        val packages = RuleEngineReference.packages
        val rules = packages.shuffled(random).take(random.nextInt(1, 4)).mapIndexed { i, pkg ->
            AppRule(
                pkg = pkg, label = pkg, stableId = "p$i",
                repeatWhilePending = chance(70),
                repeatIntervalMs = random.nextInt(5_000, 20_001),
                repeatPulseMs = random.nextInt(1, 4) * 1_000,
                durationMs = random.nextInt(1, 4) * 1_000,
                onlyWhenScreenOff = chance(20),
            )
        }
        store.cancelAlert()
        store.set("_rules", rules)
        store.set("_enabled", true)
        store.set("_respectDnd", true)
        store.set("_quietEnabled", false)
        store.set("_faceDownOnly", false)
        store.set("_batteryGuard", false)
        store.set("_saverGuard", false)
        var screenOn = false
        var keyguardLocked = true
        var dnd = false
        var quiet = false
        fun applyDevice() {
            // Settings first: the interruption-filter callback below can fire a due reminder at once.
            store.set("_quietEnabled", quiet)
            // 00:00 to 23:59, the end exclusive: quiet except in the day's last minute (see quietNow)
            store.set("_quietStart", 0)
            store.set("_quietEnd", 1439)
            store.set("_quietByDay", false)
            store.set("_quietDim", false)
            power.setIsInteractive(screenOn)
            keyguard.setKeyguardLocked(keyguardLocked)
            val filter = if (dnd) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL
            context.getSystemService(NotificationManager::class.java).setInterruptionFilter(filter)
            service.requestInterruptionFilter(filter)
            service.onInterruptionFilterChanged(filter)
        }
        applyDevice()
        service.onListenerConnected()
        idle()

        val locked = { !screenOn || keyguardLocked }
        // The simulated clock runs through many days, so now and then it is 23:59, outside the window.
        val quietNow = {
            val c = java.util.Calendar.getInstance()
            quiet && c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE) < 1439
        }
        val shade = linkedMapOf<String, StatusBarNotification>()
        val pending = linkedMapOf<String, Pending>()   // insertion order = registration order
        var nextId = 1
        var wall = 1_800_000_000_000L
        var lastAlert: JSONObject? = null
        val log = mutableListOf<String>()
        fun report(what: String) {
            val guards = Store::class.java.getDeclaredMethod("guardState").apply { isAccessible = true }.invoke(store)
            out += "stream=$stream (seed $streamSeed): $what\n  guards now=$guards\n  rules=$rules\n  log:\n" + log.takeLast(12).joinToString("\n") { "    $it" }
        }

        fun post(id: Int, title: String) {
            wall += 1_000
            val pkg = packages[id % packages.size]
            val n = NotificationCompat.Builder(context, "fuzz").setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title).setContentText("hello").build()
            val sbn = StatusBarNotification(pkg, pkg, id, null, 10123, 0, 0, n, android.os.Process.myUserHandle(), wall)
            shade[sbn.key]?.let { service.cancelNotification(it.key) }
            shadow.addActiveNotification(sbn)
            shade[sbn.key] = sbn
            val now = SystemClock.elapsedRealtime()
            store.cancelAlert()
            service.onNotificationPosted(sbn)
            idle()
            val rule = rules.firstOrNull { it.pkg == pkg }
            pending.remove(sbn.key)
            if (rule != null && rule.repeatWhilePending && locked()) pending[sbn.key] = Pending(sbn.key, rule, now)
            log += "t=$now post ${sbn.key} locked=${locked()} rule=${rule?.id} repeat=${rule?.repeatWhilePending}"
            lastAlert = field("activeAlert") as JSONObject?
        }

        fun watch(totalMs: Long, expectPulseFor: Pending?) {
            var pulsedExpected = false
            var elapsed = 0L
            while (elapsed < totalMs) {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250))
                elapsed += 250
                val now = SystemClock.elapsedRealtime()
                val alert = field("activeAlert") as JSONObject?
                val owner = field("activeAlertOwner") as String?
                if (alert != null && alert !== lastAlert && owner?.startsWith("reminder:") == true) {
                    val key = owner.removePrefix("reminder:")
                    log += "t=$now pulse $key"
                    pulses++
                    val p = pending[key]
                    val newest = pending.values.lastOrNull()
                    when {
                        key !in shade -> report("pulse for $key after it was dismissed")
                        !locked() -> report("pulse for $key while unlocked")
                        p == null -> report("pulse for $key which is not pending (unlocked since, or its rule does not remind)")
                        newest?.key != key -> report("pulse for $key while ${newest?.key} is the newest pending notification")
                        now - p.lastAtMs < p.rule.safeRepeatIntervalMs - 300 ->
                            report("pulse for $key ${now - p.lastAtMs} ms after the last, interval ${p.rule.safeRepeatIntervalMs}")
                        dnd -> report("pulse for $key during Do Not Disturb")
                        quietNow() -> report("pulse for $key during quiet hours")
                        p.rule.onlyWhenScreenOff && screenOn -> report("pulse for $key with the screen on, rule is screen-off only")
                    }
                    p?.lastAtMs = now
                    if (key == expectPulseFor?.key) pulsedExpected = true
                }
                lastAlert = alert
            }
            if (expectPulseFor != null) livenessChecks++
            if (expectPulseFor != null && !pulsedExpected) {
                report("no pulse for ${expectPulseFor.key} in ${totalMs} ms, interval ${expectPulseFor.rule.safeRepeatIntervalMs}")
            }
        }

        repeat(40) {
            when (random.nextInt(100)) {
                in 0..29 -> post(nextId++, "Message ${nextId}")
                in 30..39 -> shade.keys.randomOrNull(random)?.let { key ->
                    post(key.split('|')[2].toInt(), "Updated")
                }
                in 40..49 -> shade.values.randomOrNull(random)?.let { sbn ->
                    service.cancelNotification(sbn.key)
                    shade.remove(sbn.key)
                    pending.remove(sbn.key)
                    service.onNotificationRemoved(sbn)
                    idle()
                    log += "t=${SystemClock.elapsedRealtime()} remove ${sbn.key}"
                }
                in 50..59 -> {
                    screenOn = false; keyguardLocked = true; applyDevice()
                    context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF)); idle()
                    log += "t=${SystemClock.elapsedRealtime()} screen off"
                }
                in 60..66 -> {
                    screenOn = true; applyDevice()
                    context.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON)); idle()
                    log += "t=${SystemClock.elapsedRealtime()} screen on (keyguard)"
                }
                in 67..72 -> {
                    screenOn = true; keyguardLocked = false; applyDevice()
                    context.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
                    context.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT)); idle()
                    pending.clear()
                    log += "t=${SystemClock.elapsedRealtime()} unlock"
                }
                in 73..77 -> { dnd = !dnd; applyDevice(); idle(); log += "dnd=$dnd" }
                in 78..81 -> { quiet = !quiet; applyDevice(); idle(); log += "quiet=$quiet" }
                else -> Unit
            }
            // Mostly short gaps; now and then a long quiet wait in which the newest pending
            // notification, if nothing holds it dark, must remind.
            if (chance(25)) {
                val newest = pending.values.lastOrNull()
                val waitMs = 23_000L
                val holdsDark = dnd || quiet || !locked() || (newest?.rule?.onlyWhenScreenOff == true && screenOn)
                watch(waitMs, newest.takeIf { !holdsDark })
            } else {
                watch(random.nextLong(1, 12) * 250, null)
            }
        }
        service.onListenerDisconnected()
        controller.destroy()
        idle()
    }
}
