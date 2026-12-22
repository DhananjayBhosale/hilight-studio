package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleDraftsTest {

    @Test
    fun `new app starts with a notification rule`() {
        val draft = nextWholeAppRule("com.example", "Example", emptyList())

        assertEquals(Trigger.NOTIFICATION, draft?.trigger)
    }

    @Test
    fun `second whole app rule uses the missing foreground slot`() {
        val notification = rule(trigger = Trigger.NOTIFICATION)
        val draft = nextWholeAppRule(notification.pkg, notification.label, listOf(notification))

        assertEquals(Trigger.FOREGROUND, draft?.trigger)
        assertTrue(listOf(notification).none { it.id == draft?.id })
    }

    @Test
    fun `foreground only app receives the missing notification slot`() {
        val foreground = rule(trigger = Trigger.FOREGROUND)

        assertEquals(
            Trigger.NOTIFICATION,
            nextWholeAppRule(foreground.pkg, foreground.label, listOf(foreground))?.trigger,
        )
    }

    @Test
    fun `additional whole app rules have independent identities`() {
        val notification = rule(trigger = Trigger.NOTIFICATION)
        val foreground = notification.copy(trigger = Trigger.FOREGROUND)

        val next = nextWholeAppRule(notification.pkg, notification.label, listOf(notification, foreground))!!
        assertNotEquals(notification.id, next.id)
        assertNotEquals(foreground.id, next.id)
        assertEquals(Trigger.NOTIFICATION, next.trigger)
    }

    @Test
    fun `conversation and other app rules do not occupy a whole app slot`() {
        val conversation = rule().copy(conversationName = "Robin")
        val other = rule(pkg = "com.other")

        assertEquals(
            Trigger.NOTIFICATION,
            nextWholeAppRule("com.example", "Example", listOf(conversation, other))?.trigger,
        )
    }

    @Test
    fun `catch all uses the same two slot contract`() {
        val notification = rule(pkg = AppRule.ANY_APP)

        assertEquals(
            Trigger.FOREGROUND,
            nextWholeAppRule(AppRule.ANY_APP, "Any app", listOf(notification))?.trigger,
        )
    }

    @Test
    fun `copy keeps portable settings and clears source notification identity`() {
        val source = rule(trigger = Trigger.FOREGROUND).copy(
            enabled = false,
            pattern = Pattern.WAVE,
            randomColor = true,
            color = 0xFF123456.toInt(),
            durationMs = 23_000,
            speedMs = 337,
            brightness = 0.42f,
            onlyWhenScreenOff = true,
            onlyWhenFaceDown = true,
            keyword = "invoice",
        )

        val copy = copyWholeAppRule(source, "com.target", "Target")

        assertEquals("com.target", copy.pkg)
        assertEquals("Target", copy.label)
        assertFalse(copy.enabled)
        assertEquals(source.pattern, copy.pattern)
        assertEquals(source.randomColor, copy.randomColor)
        assertEquals(source.color, copy.color)
        assertEquals(source.durationMs, copy.durationMs)
        assertEquals(source.speedMs, copy.speedMs)
        assertEquals(source.brightness, copy.brightness)
        assertEquals(source.onlyWhenScreenOff, copy.onlyWhenScreenOff)
        assertEquals(source.onlyWhenFaceDown, copy.onlyWhenFaceDown)
        assertEquals(source.trigger, copy.trigger)
        assertEquals("", copy.keyword)
        assertNull(copy.conversationKey)
        assertNull(copy.conversationName)
        assertFalse(copy.includeGroups)
        assertFalse(copy.conversationIsGroup)
        assertNotEquals(source.id, copy.id)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `conversation rules cannot be copied between apps`() {
        copyWholeAppRule(rule().copy(conversationName = "Robin"), "com.target", "Target")
    }

    @Test
    fun `copying settings onto an app with its own rule replaces that rule`() {
        // FAIL-10: B already had an On-notification whole-app rule, and the copy added a second
        // one that could never fire ("B · 2 rules"; the first always won).
        val source = rule(pkg = "com.a").copy(stableId = "a", color = 0xFFFF0000.toInt())
        val own = rule(pkg = "com.b").copy(stableId = "b-own", label = "B")
        val existing = listOf(source, own)
        val copy = copyWholeAppRule(source, "com.b", "B")
        assertEquals(own, ruleReplacedByCopy(copy, existing))
        val draft = placedCopy(copy, existing)
        assertEquals(own.id, draft.id)
        assertEquals(source.color, draft.color)
        // Saving is id-keyed, so B keeps exactly one whole-app On-notification rule.
        val saved = existing.filterNot { it.id == draft.id } + draft
        assertEquals(1, saved.count { it.pkg == "com.b" && it.trigger == Trigger.NOTIFICATION })
        assertEquals(draft, resolveNotificationRule(saved, MessageInfo(pkg = "com.b", text = "hi")))

        // A legacy rule without a stable id is replaced by the same slot.
        val legacy = rule(pkg = "com.b")
        assertEquals(legacy.id, placedCopy(copy, listOf(legacy)).id)
    }

    @Test
    fun `editing a copy so it no longer competes keeps the target's own rule`() {
        val own = rule(pkg = "com.b").copy(stableId = "b-own")
        val copy = copyWholeAppRule(rule(pkg = "com.a"), "com.b", "B")
        for (edited in listOf(copy.copy(trigger = Trigger.FOREGROUND), copy.copy(keyword = "urgent"))) {
            assertNull(ruleReplacedByCopy(edited, listOf(own)))
            assertNotEquals(own.id, placedCopy(edited, listOf(own)).id)
        }
        // Switched onto a trigger the target already covers, it replaces that rule after all.
        val open = rule(pkg = "com.b", trigger = Trigger.FOREGROUND).copy(stableId = "b-open")
        assertEquals(open.id, placedCopy(copy.copy(trigger = Trigger.FOREGROUND), listOf(own, open)).id)
    }

    @Test
    fun `text hidden by While open never keeps a copy beside the target's While open rule`() {
        val open = rule(pkg = "com.b", trigger = Trigger.FOREGROUND).copy(stableId = "b-open")
        val copy = copyWholeAppRule(rule(pkg = "com.a"), "com.b", "B")
        // "urgent" typed on the notification copy, then the trigger switched: the field is hidden.
        val hidden = copy.copy(keyword = "urgent", trigger = Trigger.FOREGROUND)
        assertEquals(open, ruleReplacedByCopy(hidden, listOf(open)))
        val saved = placedCopy(hidden, listOf(open))
        assertEquals(open.id, saved.id)
        assertEquals("", saved.keyword)
        // The other way round: the target's While open rule carries the hidden text.
        val openWithText = open.copy(keyword = "urgent")
        assertEquals(open.id, placedCopy(copy.copy(trigger = Trigger.FOREGROUND), listOf(openWithText)).id)
    }

    @Test
    fun `a copy keeps the target's excluded apps and never switches its rule off`() {
        val own = rule(pkg = AppRule.ANY_APP).copy(stableId = "any", excludedPackages = setOf("com.bank"))
        val off = rule(pkg = "com.a").copy(enabled = false)
        val saved = placedCopy(copyWholeAppRule(off, AppRule.ANY_APP, "Any app"), listOf(own))
        assertEquals(setOf("com.bank"), saved.excludedPackages)
        assertTrue(saved.enabled)
    }

    @Test
    fun `a copy is a new rule when the target has no own rule for that trigger`() {
        val source = rule(pkg = "com.a").copy(stableId = "a")
        val text = rule(pkg = "com.b").copy(stableId = "b-text", keyword = "urgent")
        val chat = rule(pkg = "com.b").copy(stableId = "b-chat", conversationName = "Morgan")
        val whileOpen = rule(pkg = "com.b", trigger = Trigger.FOREGROUND).copy(stableId = "b-open")
        val existing = listOf(source, text, chat, whileOpen)
        val copy = copyWholeAppRule(source, "com.b", "B")
        assertNull("text, chat and While open rules are never replaced", ruleReplacedByCopy(copy, existing))
        val draft = placedCopy(copy, existing)
        assertTrue(draft.id !in setOf(text.id, chat.id, whileOpen.id, source.id))
    }

    @Test
    fun `a second enabled while open rule for one app is reported`() {
        // N-21: Store.ruleFor lights only the first, so the second was silently ignored.
        val first = rule(trigger = Trigger.FOREGROUND).withStableIdentity()
        val second = rule(trigger = Trigger.FOREGROUND).copy(stableId = "second")
        assertTrue(duplicatesWhileOpenRule(listOf(first), second))
        assertFalse(duplicatesWhileOpenRule(listOf(first), first))
        assertFalse(duplicatesWhileOpenRule(listOf(first.copy(enabled = false)), second))
        assertFalse(duplicatesWhileOpenRule(listOf(first), second.copy(trigger = Trigger.NOTIFICATION)))
    }

    @Test
    fun `a while open rule saves without the notification exclusion list`() {
        // C-10: the editor hides exclusions for While open, and ruleFor ignores them.
        val catchAll = AppRule(pkg = AppRule.ANY_APP, label = "Any", excludedPackages = setOf("com.a"))
        assertEquals(emptySet<String>(), catchAll.copy(trigger = Trigger.FOREGROUND).withoutUnusedExclusions().excludedPackages)
        assertEquals(setOf("com.a"), catchAll.withoutUnusedExclusions().excludedPackages)
    }

    @Test
    fun `picking a chat again finds its rule by key, then by name`() {
        // N-15: the lookup needed an exact key and name, so healed or renamed chats got a duplicate.
        val healed = AppRule(pkg = "com.chat", label = "Chat", conversationName = "Robin", conversationKey = "k1")
        val keyless = AppRule(pkg = "com.chat", label = "Chat", conversationName = "Alex")
        val rules = listOf(healed, keyless)
        assertEquals(healed, existingRuleForChat(rules, "com.chat", ConversationRef("com.chat", "Robin (work)", key = "k1")))
        assertEquals(healed, existingRuleForChat(rules, "com.chat", ConversationRef("com.chat", "robin")))
        assertEquals(keyless, existingRuleForChat(rules, "com.chat", ConversationRef("com.chat", "Alex", key = "k9")))
        assertEquals(null, existingRuleForChat(rules, "com.chat", ConversationRef("com.chat", "Robin", key = "k2")))
        assertEquals(null, existingRuleForChat(rules, "com.other", ConversationRef("com.other", "Robin", key = "k1")))
    }

    @Test
    fun `a same-name chat with a different key can't lend its group label`() {
        // Finding 12: knownConversation fell back to the name after a key miss even when both
        // sides had keys, so a group named like a one-to-one chat marked that rule as a group.
        val rule = AppRule(pkg = "com.chat", label = "Chat", conversationName = "Family", conversationKey = "k1")
        val otherGroup = ConversationRef("com.chat", "Family", key = "k2", isGroup = true)
        assertEquals(null, knownConversation(rule, listOf(otherGroup)))

        val same = ConversationRef("com.chat", "Family (renamed)", key = "k1")
        assertEquals(same, knownConversation(rule, listOf(otherGroup, same)))

        // One side without a key still matches by name: keyless legacy chats keep working.
        val legacySighting = ConversationRef("com.chat", "Family", isGroup = true)
        assertEquals(legacySighting, knownConversation(rule, listOf(otherGroup, legacySighting)))
        val keylessRule = rule.copy(conversationKey = null)
        assertEquals(otherGroup, knownConversation(keylessRule, listOf(otherGroup)))
        assertEquals(null, knownConversation(rule, listOf(ConversationRef("com.other", "Family"))))
    }

    @Test fun `chat names decide only when a key is missing`() {
        assertTrue(sameChatByName(null, "Sam", "k", "sam"))
        assertTrue(sameChatByName("k", "Sam", null, "Sam"))
        assertFalse(sameChatByName("k1", "Sam", "k2", "Sam"))
        assertFalse(sameChatByName(null, "", null, ""))
    }

    @Test fun `legacy identity survives editing trigger and learning chat key`() {
        val legacy = rule().copy(conversationName = "Alex")
        val migrated = legacy.withStableIdentity()
        assertEquals(legacy.id, migrated.id)
        assertEquals(migrated.id, migrated.copy(conversationKey = "learned", trigger = Trigger.FOREGROUND).id)
        assertEquals(migrated, AppRule.fromJson(migrated.toPrefsJson()))
    }

    @Test fun `app color copy resolves target while keeping manual fallback`() {
        val source = rule().copy(useAppColor = true, stableId = "source", color = 0xff123456.toInt())
        val copied = copyWholeAppRule(source, "target.app", "Target")
        assertTrue(copied.useAppColor)
        assertEquals(source.color, copied.color)
        assertEquals("target.app", copied.pkg)
        assertNotEquals(source.id, copied.id)
    }

    @Test
    fun `a copy given the text of an existing text rule replaces that rule`() {
        // B1: the copy was saved beside it as a second rule with the same text, which never fired.
        val own = rule(pkg = "com.b").copy(stableId = "b-own")
        val text = rule(pkg = "com.b").copy(stableId = "b-text", keyword = "Urgent ")
        val existing = listOf(own, text)
        val copy = copyWholeAppRule(rule(pkg = "com.a"), "com.b", "B")
        val typed = copy.copy(keyword = " urgent")
        assertEquals(text, ruleReplacedByCopy(typed, existing))
        assertEquals(text.id, placedCopy(typed, existing).id)
        // Another text, or another app's text rule, leaves every rule in place.
        assertNull(ruleReplacedByCopy(copy.copy(keyword = "urgently"), existing))
        assertNull(ruleReplacedByCopy(typed.copy(pkg = "com.c"), existing))
        assertEquals(own, ruleReplacedByCopy(copy, existing))
    }

    @Test
    fun `the order hint shows only where another rule can compete`() {
        val only = rule().copy(stableId = "only")
        val otherApp = rule(pkg = "com.other").copy(stableId = "other")
        assertFalse(showsRuleOrderHint(only, emptyList()))
        assertFalse(showsRuleOrderHint(only, listOf(otherApp, rule(pkg = AppRule.ANY_APP))))
        assertTrue(showsRuleOrderHint(only, listOf(only.copy(stableId = "second"))))
        assertTrue(showsRuleOrderHint(only, listOf(only.copy(stableId = "chat", conversationName = "Alex"))))
        assertTrue(showsRuleOrderHint(only, listOf(rule(pkg = AppRule.ANY_APP).copy(keyword = "urgent"))))
    }

    @Test
    fun `only the first reason a rule that is on cannot light is shown`() {
        val notification = rule()
        val whileOpen = rule(trigger = Trigger.FOREGROUND)
        val both = listOf(whileOpen, notification)
        fun block(rules: List<AppRule>, on: Boolean = true, notif: Boolean = true, usage: Boolean = true) =
            ruleBlock(rules, emptyList(), on, notif, usage)

        assertNull(block(both))
        assertEquals(RuleBlock.HILIGHT_OFF, block(both, on = false, notif = false, usage = false))
        assertEquals(RuleBlock.NOTIFICATION_ACCESS, block(both, notif = false, usage = false))
        assertEquals(RuleBlock.USAGE_ACCESS, block(both, usage = false))
        // Access that no rule needs is not missed, and a rule that is off is not blocked.
        assertNull(block(listOf(notification), usage = false))
        assertNull(block(listOf(whileOpen), notif = false))
        assertNull(block(both.map { it.copy(enabled = false) }, on = false, notif = false, usage = false))
        assertNull(block(emptyList(), on = false, notif = false, usage = false))
        // Microphone and camera rules need HiLight on, but neither access.
        val microphone = listOf(PrivacyRule.default(PrivacyActivity.MICROPHONE))
        assertEquals(RuleBlock.HILIGHT_OFF, ruleBlock(emptyList(), microphone, false, false, false))
        assertNull(ruleBlock(emptyList(), microphone, true, false, false))
    }

    @Test
    fun `a card names only the conditions its rule waits for`() {
        assertEquals(emptyList<Int>(), ruleConditions(rule()))
        val all = rule().copy(onlyWhenScreenOff = true, onlyWhenFaceDown = true, repeatWhilePending = true)
        assertEquals(
            listOf(
                R.string.suppression_screen_on, R.string.suppression_not_face_down,
                R.string.rules_card_reminders,
            ),
            ruleConditions(all),
        )
        assertEquals(
            listOf(R.string.suppression_screen_on, R.string.rules_card_reminders),
            ruleConditions(all.copy(onlyWhenFaceDown = false)),
        )
        // Store.ruleFor ignores them for While open.
        assertEquals(emptyList<Int>(), ruleConditions(all.copy(trigger = Trigger.FOREGROUND)))
    }

    private fun rule(
        pkg: String = "com.example",
        trigger: Trigger = Trigger.NOTIFICATION,
    ) = AppRule(pkg = pkg, label = "Example", trigger = trigger)
}
