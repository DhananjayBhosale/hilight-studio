package com.hilight.studio

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.test.core.app.ApplicationProvider
import com.hilight.studio.Fixtures.set
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.time.Duration
import java.util.Calendar
import kotlin.random.Random

/**
 * Seeded end-to-end fuzz of the flash decision: random rule sets, random notification streams (new
 * posts, new messages on the same notification, identical re-posts, late messages, removals and
 * resends, group summaries, ongoing notifications, listener rebinds, the wall clock set back) and
 * random device state (screen, face-down sensor, Do Not Disturb, quiet hours, Battery Saver, battery
 * level, the master switch), all driven through the real [NotificationTrigger] into the real [Store].
 *
 * After every event the rule whose flash [Store] installed is compared with what
 * [RuleEngineReference] plus the documented guards say should flash. The model works from what the
 * stream generator knows was sent, never from what the listener read, so a mis-read shows up too.
 *
 * Fixed seed and a modest stream count in the suite; `HILIGHT_FUZZ_STREAMS=2000` for a deep local run.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class NotificationDecisionFuzzTest {

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var store: Store
    private val seed = fuzzSetting("seed")?.toLongOrNull() ?: 20261211L
    private val streams = fuzzSetting("streams")?.toIntOrNull() ?: 40
    private val eventsPerStream = 30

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

    @Suppress("UNCHECKED_CAST")
    private fun activeRuleId(): String? =
        Store::class.java.getDeclaredField("activeAlertRuleId").apply { isAccessible = true }.get(store) as String?

    // ------------------------------------------------------------------ the world the stream lives in

    private data class Chat(
        val pkg: String,
        val shortcutId: String?,
        val sender: String?,
        val group: String?,
        val messaging: Boolean,
        val plainTitle: String?,
    )

    /** One posted notification as the generator built it. */
    private data class Posted(
        val id: Int,
        val chat: Chat,
        val text: String,
        val stampMs: Long,
        val postTimeMs: Long,
        val contentId: Int,
        val summary: Boolean = false,
        val ongoing: Boolean = false,
    ) {
        val key: String get() = "0|${chat.pkg}|$id|null|10123"
        val info: MessageInfo
            get() = MessageInfo(
                pkg = chat.pkg,
                notifKey = key,
                shortcutId = chat.shortcutId,
                sender = if (chat.messaging) chat.sender else null,
                conversationTitle = if (chat.messaging) chat.group else null,
                title = shownTitle,
                text = text,
                isGroupSummary = summary,
                isOngoing = ongoing,
                isMessagingStyle = chat.messaging,
            )
        /** What Android shows as the title; a group chat's becomes "Group: Sender". */
        val shownTitle: String?
            get() = when {
                !chat.messaging -> chat.plainTitle
                chat.group != null -> "${chat.group}: ${chat.sender}"
                else -> chat.sender
            }
        val title: String? get() = if (chat.messaging) (chat.group ?: chat.sender) else chat.plainTitle
    }

    private data class Env(
        var enabled: Boolean = true,
        var screenOn: Boolean = false,
        var faceDownState: FaceDownState = FaceDownState.INACTIVE,
        var faceDownSampleMs: Long = 0L,
        var listenerFilter: Int = NotificationManager.INTERRUPTION_FILTER_ALL,
        var systemFilter: Int = NotificationManager.INTERRUPTION_FILTER_ALL,
        var respectDnd: Boolean = true,
        var globalFaceDownOnly: Boolean = false,
        var globalScreenOffOnly: Boolean = false,
        var quietEnabled: Boolean = false,
        var quietDim: Boolean = false,
        var quietByDay: Boolean = false,
        var inQuietWindow: Boolean = false,
        var saverGuard: Boolean = true,
        var powerSave: Boolean = false,
        var batteryGuard: Boolean = true,
        var batteryMinPct: Int = 10,
        var batteryLevel: Int = 80,
        var charging: Boolean = false,
    ) {
        fun faceDownAt(now: Long) = faceDownState == FaceDownState.FACE_DOWN && faceDownSampleMs > 0 &&
            now >= faceDownSampleMs && now - faceDownSampleMs <= FACE_DOWN_STALE_AFTER_MS

        fun inDnd(): Boolean {
            val filter = if (listenerFilter == NotificationManager.INTERRUPTION_FILTER_UNKNOWN) systemFilter else listenerFilter
            return filter != NotificationManager.INTERRUPTION_FILTER_ALL
        }

        fun guards(now: Long) = GuardState(
            screenOffOnly = globalScreenOffOnly, screenOn = screenOn,
            faceDownOnly = globalFaceDownOnly, faceDown = faceDownAt(now),
            quietEnabled = quietEnabled, quietDim = quietDim, inQuietWindow = inQuietWindow,
            saverGuard = saverGuard, powerSaveMode = powerSave,
            batteryGuard = batteryGuard, batteryPct = if (charging) 100 else batteryLevel,
            batteryMinPct = batteryMinPct,
        )
    }

    /** What should flash for [p], from the rules in force and the device state, or null. */
    private fun expected(rules: List<AppRule>, p: Posted, env: Env, now: Long): AppRule? {
        val rule = RuleEngineReference.resolve(rules, p.info) ?: return null
        if (!env.enabled) return null
        if (rule.onlyWhenScreenOff && env.screenOn) return null
        if (rule.onlyWhenFaceDown && !env.faceDownAt(now)) return null
        if (env.respectDnd && env.inDnd()) return null
        if (!RuleEngineReference.flashAllowed(env.guards(now))) return null
        return rule
    }

    // ------------------------------------------------------------------ applying the world to Android

    private fun apply(env: Env, service: NotificationTrigger) {
        store.set("_enabled", env.enabled)
        store.set("_respectDnd", env.respectDnd)
        store.set("_faceDownOnly", env.globalFaceDownOnly)
        store.set("_screenOffOnly", env.globalScreenOffOnly)
        store.set("_saverGuard", env.saverGuard)
        store.set("_batteryGuard", env.batteryGuard)
        store.set("_batteryMinPct", env.batteryMinPct)
        shadowOf(context.getSystemService(PowerManager::class.java)).apply {
            setIsInteractive(env.screenOn)
            setIsPowerSaveMode(env.powerSave)
        }
        context.sendStickyBroadcast(
            Intent(Intent.ACTION_BATTERY_CHANGED)
                .putExtra(BatteryManager.EXTRA_LEVEL, env.batteryLevel)
                .putExtra(BatteryManager.EXTRA_SCALE, 100)
                .putExtra(BatteryManager.EXTRA_PLUGGED, if (env.charging) BatteryManager.BATTERY_PLUGGED_AC else 0),
        )
        context.getSystemService(NotificationManager::class.java).setInterruptionFilter(env.systemFilter)
        store.updateFaceDownSensorState(env.faceDownState, env.faceDownSampleMs)
        service.requestInterruptionFilter(env.listenerFilter)
        service.onInterruptionFilterChanged(env.listenerFilter)
        applyQuiet(env)
    }

    /** Puts the real clock's current minute inside, or well outside, the quiet window. */
    private fun applyQuiet(env: Env) {
        val now = Calendar.getInstance()
        val minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val start = if (env.inQuietWindow) (minute + 1440 - 60) % 1440 else (minute + 120) % 1440
        val end = if (env.inQuietWindow) (minute + 60) % 1440 else (minute + 240) % 1440
        store.set("_quietEnabled", env.quietEnabled)
        store.set("_quietDim", env.quietDim)
        store.set("_quietByDay", env.quietByDay)
        store.set("_quietStart", start)
        store.set("_quietEnd", end)
        val today = (now.get(Calendar.DAY_OF_WEEK) + 5) % 7
        // Today and yesterday hold the same window, so a window that crosses midnight is in force now
        // whether it started tonight or last night; the other days are off.
        val yesterday = (today + 6) % 7
        store.set("_quietDays", List(7) { QuietDay(enabled = it == today || it == yesterday, startMin = start, endMin = end) })
    }

    private fun notificationFor(p: Posted): android.app.Notification {
        val b = NotificationCompat.Builder(context, "fuzz")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(p.title)
            .setContentText(p.text)
            .setWhen(p.postTimeMs)
        p.chat.shortcutId?.let { b.setShortcutId(it) }
        if (p.chat.messaging) {
            val me = Person.Builder().setName("Me").build()
            val style = NotificationCompat.MessagingStyle(me)
                .addMessage(p.text, p.stampMs, Person.Builder().setName(p.chat.sender).build())
            if (p.chat.group != null) style.setConversationTitle(p.chat.group).setGroupConversation(true)
            b.setStyle(style)
        }
        if (p.summary) b.setGroup("bundle").setGroupSummary(true)
        if (p.ongoing) b.setOngoing(true)
        return b.build()
    }

    private fun sbnFor(p: Posted) = StatusBarNotification(
        p.chat.pkg, p.chat.pkg, p.id, null, 10123, 0, 0, notificationFor(p), android.os.Process.myUserHandle(), p.postTimeMs,
    )

    // ------------------------------------------------------------------ the fuzz

    @Test
    fun `flash decisions agree with the reference model`() {
        println("NotificationDecisionFuzzTest seed=$seed streams=$streams")
        val disagreements = mutableListOf<String>()
        val first = fuzzSetting("first")?.toIntOrNull() ?: 0
        for (stream in first until first + streams) {
            runStream(seed + stream, stream, disagreements)
            if (disagreements.size >= 50) break
        }
        if (disagreements.isNotEmpty()) {
            fail("${disagreements.size} disagreement(s), first ones:\n" + disagreements.take(20).joinToString("\n\n"))
        }
    }

    private fun <T> Random.pick(list: List<T>): T = list[nextInt(list.size)]
    private fun Random.chance(percent: Int) = nextInt(100) < percent

    private fun randomChat(random: Random): Chat {
        val names = listOf("Robin", "robin 🇮🇳", "Robin (work)", "Casey", "Morgan", "Team Rocket", "アキラ", "Ana", "Bob")
        val messaging = random.chance(70)
        return Chat(
            pkg = random.pick(RuleEngineReference.packages),
            shortcutId = if (random.chance(50)) random.pick(listOf("chat-1", "chat-2", "chat-3")) else null,
            sender = random.pick(names),
            group = if (messaging && random.chance(30)) random.pick(listOf("Team Rocket", "Family", "Robin")) else null,
            messaging = messaging,
            plainTitle = if (random.chance(80)) "${random.pick(names)}${if (random.chance(30)) " (#general, Server)" else ""}" else null,
        )
    }

    private fun randomEnv(random: Random, env: Env, now: Long) {
        when (random.nextInt(15)) {
            0 -> env.screenOn = !env.screenOn
            1, 2 -> {
                env.faceDownState = random.pick(
                    listOf(FaceDownState.FACE_DOWN, FaceDownState.FACE_DOWN, FaceDownState.NOT_FACE_DOWN, FaceDownState.INACTIVE, FaceDownState.STALE),
                )
                env.faceDownSampleMs = if (env.faceDownState == FaceDownState.FACE_DOWN || env.faceDownState == FaceDownState.NOT_FACE_DOWN) {
                    now - random.nextLong(0, 4_000)
                } else 0L
            }
            3 -> {
                env.listenerFilter = random.pick(
                    listOf(
                        NotificationManager.INTERRUPTION_FILTER_ALL, NotificationManager.INTERRUPTION_FILTER_ALL,
                        NotificationManager.INTERRUPTION_FILTER_PRIORITY, NotificationManager.INTERRUPTION_FILTER_NONE,
                        NotificationManager.INTERRUPTION_FILTER_ALARMS,
                    ),
                )
                env.systemFilter = env.listenerFilter
            }
            4 -> env.respectDnd = !env.respectDnd
            5 -> env.globalFaceDownOnly = random.chance(30)
            6 -> env.globalScreenOffOnly = !env.globalScreenOffOnly
            7 -> { env.quietEnabled = random.chance(50); env.quietDim = random.chance(30); env.quietByDay = random.nextBoolean(); env.inQuietWindow = random.nextBoolean() }
            8 -> { env.saverGuard = random.chance(70); env.powerSave = random.chance(30) }
            9 -> { env.batteryGuard = random.chance(70); env.batteryMinPct = random.nextInt(5, 51); env.batteryLevel = random.nextInt(0, 101); env.charging = random.chance(30) }
            10 -> env.enabled = random.chance(90)
            else -> Unit
        }
    }

    private fun runStream(streamSeed: Long, stream: Int, out: MutableList<String>) {
        val random = Random(streamSeed)
        val controller = Robolectric.buildService(NotificationTrigger::class.java).create()
        val service = controller.get()
        val shadow = shadowOf(service)
        ShadowLog.clear()

        store.cancelAlert()
        store.set("_rules", RuleEngineReference.randomRules(random, random.nextInt(1, 7)))
        val env = Env(screenOn = random.nextBoolean())
        apply(env, service)
        service.onListenerConnected()
        idle()

        var wall = 1_800_000_000_000L + random.nextLong(0, 1_000_000_000)
        var nextId = 1
        var nextContent = 1
        val shade = linkedMapOf<String, Posted>()          // what is on screen, by key
        val removed = mutableListOf<Posted>()               // dismissed, available for a resend
        val acted = mutableMapOf<String, MutableSet<Int>>() // plain notifications: content already acted on
        val chatStamps = mutableMapOf<String, Long>()       // chat notifications: newest stamp acted on
        val history = mutableListOf<String>()

        fun post(p: Posted, why: String) {
            store.cancelAlert()
            LiveAdbHeartbeat.write(context)
            idle()
            val now = SystemClock.elapsedRealtime()
            val rulesBefore = store.rules.value
            val sbn = sbnFor(p)
            val read = NotificationPeek.read(sbn)
            val sent = p.info
            if (listOf(read.shortcutId, read.sender, read.conversationTitle, read.title, read.text, read.isGroupSummary, read.isOngoing) !=
                listOf(sent.shortcutId, sent.sender, sent.conversationTitle, sent.title, sent.text, sent.isGroupSummary, sent.isOngoing)
            ) {
                out += "stream=$stream (seed $streamSeed): the listener read something other than what was posted\n  sent=$sent\n  read=$read"
            }
            shade[p.key]?.let { service.cancelNotification(it.key) }
            shadow.addActiveNotification(sbn)
            shade[p.key] = p
            service.onNotificationPosted(sbn)
            idle()

            // Group summaries and ongoing notifications never flash. A chat message is news when it is
            // newer than the last one acted on for this notification since it was last dismissed
            // (README/TECHNICAL: an older stamp looks like a resend). A plain
            // notification carries no message stamp; any post with content not yet acted on is news.
            val news = !p.summary && !p.ongoing && if (p.chat.messaging) {
                val last = chatStamps[p.key]
                (last == null || p.stampMs > last).also { if (it) chatStamps[p.key] = p.stampMs }
            } else {
                acted.getOrPut(p.key) { mutableSetOf() }.add(p.contentId)
            }
            val want = if (news) expected(rulesBefore, p, env, now) else null
            val got = activeRuleId()
            history += "$why ${p.key} content=${p.contentId} stamp=${p.stampMs} post=${p.postTimeMs} -> want=${want?.id} got=$got"
            if (want?.id != got) {
                out += "stream=$stream (seed $streamSeed) event ${history.size}: $why\n" +
                    "  posted=$p\n  env=$env faceDownNow=${env.faceDownAt(now)}\n" +
                    "  rules=\n" + rulesBefore.joinToString("\n") { "    $it" } +
                    "\n  want=${want?.id} got=$got\n  history:\n" + history.takeLast(8).joinToString("\n") { "    $it" }
            }
            // The only rule change a post may cause: a name-matched chat rule learning this chat's id.
            val rulesAfter = store.rules.value
            if (rulesAfter != rulesBefore) {
                val resolved = RuleEngineReference.resolve(rulesBefore, p.info)
                val ok = rulesAfter.size == rulesBefore.size && rulesAfter.indices.all { i ->
                    rulesAfter[i] == rulesBefore[i] || (
                        rulesBefore[i] == resolved && rulesBefore[i].conversationKey.isNullOrBlank() &&
                            rulesAfter[i] == rulesBefore[i].copy(conversationKey = p.chat.shortcutId)
                        )
                }
                if (!ok) {
                    out += "stream=$stream (seed $streamSeed) event ${history.size}: unexpected rule change\n  posted=$p\n" +
                        "  reference resolved=${resolved?.id}\n  before=$rulesBefore\n  after=$rulesAfter\n  history:\n" +
                        history.takeLast(8).joinToString("\n") { "    $it" }
                }
            }
        }

        repeat(eventsPerStream) {
            randomEnv(random, env, SystemClock.elapsedRealtime())
            apply(env, service)
            val step = if (random.chance(10)) random.nextLong(5_000, 120_000) else random.nextLong(0, 3_000)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(step))
            wall += step
            val active = shade.values.filter { !it.summary && !it.ongoing }
            when (random.nextInt(100)) {
                in 0..29 -> {
                    val p = Posted(nextId++, randomChat(random), "hello ${random.pick(listOf("", "urgent", "otp", "rocket"))}".trim(), wall, wall, nextContent++)
                    post(p, "new")
                }
                in 30..49 -> active.randomOrNull(random)?.let { old ->
                    post(old.copy(text = "next ${random.pick(listOf("", "URGENT", "otp"))}".trim(), stampMs = wall, postTimeMs = wall, contentId = nextContent++), "next-message")
                }
                in 50..61 -> active.randomOrNull(random)?.let { post(it, "repost") }
                in 62..67 -> active.randomOrNull(random)?.takeIf { it.chat.messaging }?.let { old ->
                    post(old.copy(text = "late", stampMs = old.stampMs - random.nextLong(1, 60_000), postTimeMs = wall, contentId = nextContent++), "late-message")
                }
                in 68..77 -> active.randomOrNull(random)?.let { p ->
                    val sbn = sbnFor(p)
                    service.cancelNotification(p.key)
                    shade.remove(p.key)
                    removed += p
                    acted.remove(p.key)
                    chatStamps.remove(p.key)
                    service.onNotificationRemoved(sbn)
                    idle()
                    history += "remove ${p.key}"
                }
                in 78..83 -> removed.randomOrNull(random)?.takeIf { it.key !in shade }?.let { p ->
                    removed.remove(p)
                    post(p, "resend-after-remove")
                }
                in 84..87 -> post(Posted(nextId++, randomChat(random), "3 new messages", wall, wall, nextContent++, summary = true), "summary")
                in 88..91 -> post(Posted(nextId++, randomChat(random), "backup running", wall, wall, nextContent++, ongoing = true), "ongoing")
                in 92..95 -> {
                    val back = random.nextLong(60_000, 7_200_000)
                    wall -= back
                    history += "clock set back ${back / 1000}s"
                }
                else -> {
                    service.onListenerDisconnected()
                    // What is still shown counts as acted on; anything else was forgotten when removed.
                    active.forEach { p ->
                        if (p.chat.messaging) chatStamps[p.key] = maxOf(chatStamps[p.key] ?: 0L, p.stampMs)
                        else acted[p.key] = mutableSetOf(p.contentId)
                    }
                    service.onListenerConnected()
                    apply(env, service)
                    idle()
                    history += "listener rebind"
                }
            }
        }
        val failures = ShadowLog.getLogsForTag("HiLightNotif").filter { it.type >= Log.WARN }
        if (failures.isNotEmpty()) {
            out += "stream=$stream: listener logged failures: " + failures.joinToString { "${it.msg} ${it.throwable}" }
        }
        service.onListenerDisconnected()
        controller.destroy()
        idle()
    }
}
