package com.hilight.studio

import android.app.NotificationManager
import com.hilight.studio.Fixtures.set
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The inspector says what HiLight decided for each notification, and never which rule by name. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class InspectorOutcomeTest {
    private val mail = AppRule("com.example.mail", "Mail", durationMs = 30_000, stableId = "mail")
    private val chat = AppRule("com.example.chat", "Chat", durationMs = 30_000, stableId = "chat")
    private val anyApp = AppRule(AppRule.ANY_APP, "Any app", durationMs = 30_000, stableId = "any")

    private val ListenerRig.outcomes get() = store.recentPeeks.value.map { it.outcome }
    private fun matched(verdict: PeekVerdict, kind: RuleKind = RuleKind.APP) = PeekOutcome(verdict, kind)
    private fun alone(verdict: PeekVerdict) = PeekOutcome(verdict)

    @Test fun `a rule that takes the notification reads light requested`() {
        val rig = ListenerRig(mail)
        rig.post(1, mail.pkg, "hello", 1_000)
        assertEquals("mail", rig.flashing)
        assertEquals(listOf(matched(PeekVerdict.REQUESTED)), rig.outcomes)
    }

    @Test fun `the kind of rule is told, for Any app and for a keyword rule`() {
        val rig = ListenerRig(anyApp, mail.copy(keyword = "code", stableId = "code"))
        rig.post(1, "com.example.other", "hello", 1_000)
        rig.post(2, mail.pkg, "code 1234", 2_000)
        assertEquals(
            listOf(matched(PeekVerdict.REQUESTED, RuleKind.PHRASE), matched(PeekVerdict.REQUESTED, RuleKind.ANY_APP)),
            rig.outcomes,
        )
    }

    @Test fun `a notification no rule covers reads no rule`() {
        val rig = ListenerRig(mail)
        rig.post(1, chat.pkg, "hello", 1_000)
        assertNull(rig.flashing)
        assertEquals(listOf(alone(PeekVerdict.NO_RULE)), rig.outcomes)
    }

    @Test fun `HiLight switched off is named`() {
        val rig = ListenerRig(mail)
        rig.store.set("_enabled", false)
        rig.post(1, mail.pkg, "hello", 1_000)
        assertNull(rig.flashing)
        assertEquals(listOf(matched(PeekVerdict.HILIGHT_OFF)), rig.outcomes)
    }

    @Test fun `the rule's screen-off condition is named`() {
        val rig = ListenerRig(mail.copy(onlyWhenScreenOff = true))
        rig.screenOn(true)
        rig.post(1, mail.pkg, "hello", 1_000)
        assertNull(rig.flashing)
        assertEquals(listOf(matched(PeekVerdict.SCREEN_ON)), rig.outcomes)
    }

    @Test fun `Do Not Disturb is named`() {
        val rig = ListenerRig(mail)
        rig.filter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        rig.post(1, mail.pkg, "hello", 1_000)
        assertNull(rig.flashing)
        assertEquals(listOf(matched(PeekVerdict.DO_NOT_DISTURB)), rig.outcomes)
    }

    @Test fun `a re-post is its own entry and leaves the first answer alone`() {
        val rig = ListenerRig(mail)
        rig.post(1, mail.pkg, "hello", 1_000)
        rig.post(1, mail.pkg, "hello", 1_000)
        assertEquals(listOf(alone(PeekVerdict.UPDATE), matched(PeekVerdict.REQUESTED)), rig.outcomes)
    }

    @Test fun `an ongoing notification stays out of the inspector`() {
        val rig = ListenerRig(mail)
        rig.post(1, mail.pkg, "hello", 1_000)
        repeat(3) { rig.post(2, mail.pkg, "backing up $it", 2_000L + it, ongoing = true) }
        assertEquals(listOf(matched(PeekVerdict.REQUESTED)), rig.outcomes)
    }

    @Test fun `an alert that lost its turn while its icon colour was read says so`() {
        val rig = ListenerRig(mail.copy(useAppColor = true), chat)
        val mutex = iconMutex()
        runBlocking { mutex.lock() }
        try {
            rig.post(1, mail.pkg, "first", 1_000)
            assertEquals("still waiting for its colour", listOf<PeekOutcome?>(null), rig.outcomes)
            rig.post(2, chat.pkg, "second", 2_000)
        } finally {
            mutex.unlock()
        }
        awaitLookups(rig)
        assertEquals(listOf(matched(PeekVerdict.REQUESTED), matched(PeekVerdict.GONE)), rig.outcomes)
    }

    @Test fun `an answer that comes after notification access went is dropped`() {
        val rig = ListenerRig(mail.copy(useAppColor = true))
        val mutex = iconMutex()
        runBlocking { mutex.lock() }
        try {
            rig.post(1, mail.pkg, "first", 1_000)
            rig.store.forgetPeeks()
            rig.idle()
        } finally {
            mutex.unlock()
        }
        awaitLookups(rig)
        assertTrue(rig.store.recentPeeks.value.isEmpty())
    }

    @Test fun `an answer for an entry that has left the list changes nothing`() {
        val rig = ListenerRig(mail)
        rig.post(1, mail.pkg, "hello", 1_000)
        val first = rig.store.recentPeeks.value.single().id
        repeat(30) { rig.post(100 + it, chat.pkg, "note $it", 2_000L + it) }
        val full = rig.store.recentPeeks.value
        assertEquals(30, full.size)
        assertFalse("the oldest entry has left", full.any { it.id == first })
        rig.store.notePeekOutcome(first, alone(PeekVerdict.GROUP_SUMMARY))
        rig.idle()
        assertEquals(full, rig.store.recentPeeks.value)
    }

    // ---- why no rule answered: only the one reason that holds

    private fun info(pkg: String = mail.pkg, text: String = "hello", silent: Boolean = false) =
        MessageInfo(pkg = pkg, title = "Title", text = text, isSilent = silent)

    @Test fun `a rule that is off, a missing phrase and an excluded app are each named`() {
        assertEquals(alone(PeekVerdict.RULE_OFF), missOutcome(listOf(mail.copy(enabled = false)), info()))
        assertEquals(alone(PeekVerdict.PHRASE_MISSING), missOutcome(listOf(mail.copy(keyword = "code")), info()))
        assertEquals(
            alone(PeekVerdict.APP_EXCLUDED),
            missOutcome(listOf(anyApp.copy(excludedPackages = setOf(mail.pkg))), info()),
        )
        assertEquals(alone(PeekVerdict.NO_RULE), missOutcome(listOf(chat), info()))
        assertEquals(
            "a While open rule never takes a notification",
            alone(PeekVerdict.NO_RULE),
            missOutcome(listOf(mail.copy(trigger = Trigger.FOREGROUND, enabled = false)), info()),
        )
    }

    @Test fun `a notification that could not be read gets no guess about why nothing matched`() {
        val unread = MessageInfo(pkg = mail.pkg, readFailed = true)
        assertNull(missOutcome(listOf(mail.copy(keyword = "code")), unread))
        assertNull(missOutcome(listOf(mail.copy(conversationName = "Sam")), unread))
        assertNull(missOutcome(emptyList(), unread))
    }

    @Test fun `two reasons at once read as no rule, so neither rule is blamed wrongly`() {
        val rules = listOf(mail.copy(enabled = false), mail.copy(keyword = "code", stableId = "code"))
        assertNull(resolveNotificationRule(rules, info()))
        assertEquals(alone(PeekVerdict.NO_RULE), missOutcome(rules, info()))
    }

    @Test fun `a silent notification names the rule that ignored it, even above a rule that would light`() {
        val person = mail.copy(conversationName = "Title", ignoreSilent = true, stableId = "person")
        val rules = listOf(person, mail)
        assertNull("the chat rule wins and keeps the app rule quiet", resolveNotificationRule(rules, info(silent = true)))
        assertEquals(matched(PeekVerdict.SILENT, RuleKind.CHAT), missOutcome(rules, info(silent = true)))
        assertEquals("person", resolveNotificationRule(rules, info())?.stableId)
    }

    // ---- the export

    @Test fun `the export carries two fixed codes and never the rule's name, chat or phrase`() {
        val peek = MessageInfo(pkg = chat.pkg, sender = null, title = "Private title")
        val json = peeksToJson(
            listOf(peek, peek), "note",
            outcomes = listOf(PeekOutcome(PeekVerdict.REQUESTED, RuleKind.CHAT), null),
        )
        val rows = JSONObject(json).getJSONArray("peeks")
        assertEquals("light_requested", rows.getJSONObject(0).getString("result"))
        assertEquals("chat", rows.getJSONObject(0).getString("rule"))
        assertTrue(rows.getJSONObject(1).isNull("result"))
        assertTrue(rows.getJSONObject(1).isNull("rule"))
        assertFalse(json.contains("Private title"))
        assertEquals(PeekVerdict.entries.size, PeekVerdict.entries.map { it.code }.toSet().size)
    }

    // ---- "Add app rule" from a notification no rule matched

    @Test fun `Add app rule opens a notification rule, with a colour of its own`() {
        val whileOpen = mail.copy(trigger = Trigger.FOREGROUND)
        val opened = ruleForNotification(mail.pkg, "Mail", listOf(whileOpen, chat))
        assertTrue(opened.isNew)
        assertEquals(Trigger.NOTIFICATION, opened.rule.trigger)
        assertEquals(mail.pkg, opened.rule.pkg)
        assertEquals("", opened.rule.keyword)
        assertEquals(nextRuleColour(listOf(whileOpen, chat)), opened.rule.color)
        assertFalse(opened.rule.color == whileOpen.color)
    }

    @Test fun `Add app rule opens the app's own notification rule when it has one`() {
        val stored = mail.copy(enabled = false, keyword = "code")
        val opened = ruleForNotification(mail.pkg, "Mail", listOf(chat, stored))
        assertFalse(opened.isNew)
        assertEquals(stored, opened.rule)
        assertNull("a chat rule is not the app's rule", notificationAppRule(listOf(mail.copy(conversationName = "Sam")), mail.pkg))
    }

    private fun iconMutex() =
        AppColor::class.java.getDeclaredField("mutex").apply { isAccessible = true }.get(AppColor) as Mutex

    private fun awaitLookups(rig: ListenerRig) {
        val scope = NotificationTrigger::class.java.getDeclaredField("observationScope")
            .apply { isAccessible = true }.get(rig.service) as CoroutineScope
        val giveUp = System.nanoTime() + 5_000_000_000
        // The three collectors stay; a fourth child is a lookup still running.
        while (scope.coroutineContext.job.children.count() > 3) {
            check(System.nanoTime() < giveUp) { "the icon lookup never finished" }
            rig.idle()
            Thread.sleep(5)
        }
        rig.idle()
    }
}
