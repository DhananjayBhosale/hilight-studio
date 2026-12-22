package com.hilight.studio

import com.hilight.studio.Fixtures.set
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A rule about one person that also covers groups stays about that person. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class PersonRuleInGroupsTest {
    private val robin = AppRule("com.chat", "Chat", conversationName = "Robin", includeGroups = true, stableId = "robin")

    private fun message(sender: String, group: String? = null, key: String?) = MessageInfo(
        pkg = "com.chat", sender = sender, conversationTitle = group, title = group ?: sender, shortcutId = key,
        isMessagingStyle = true,
    )

    private fun learnedKey(rule: AppRule, info: MessageInfo): String? {
        val store = Fixtures.freshStore()
        store.set("_rules", listOf(rule))
        store.noteRuleFired(rule, info)
        shadowOf(Looper.getMainLooper()).idle()
        return store.rules.value.single().conversationKey
    }

    @Test fun `a person's rule never learns the id of a group they post in`() {
        assertNull(learnedKey(robin, message("Robin", "Hiking", "group-1")))
        assertNull("nor of a group named like them", learnedKey(robin, message("Morgan", "Robin", "group-2")))
        assertEquals("robin-1", learnedKey(robin, message("Robin", null, "robin-1")))
    }

    @Test fun `a group's own rule still learns its id`() {
        val group = robin.copy(conversationName = "Hiking", includeGroups = false, conversationIsGroup = true)
        assertEquals("group-1", learnedKey(group, message("Morgan", "Hiking", "group-1")))
        assertEquals("group-1", learnedKey(group.copy(conversationIsGroup = false), message("Morgan", "Hiking", "group-1")))
    }

    @Test fun `once their own chat is known they still light from groups, and nobody else does`() {
        val known = robin.copy(conversationKey = "robin-1")
        assertEquals(MatchStrength.KEY, ConversationMatch.strength(known, message("Robin", null, "robin-1")))
        assertEquals(MatchStrength.NAME, ConversationMatch.strength(known, message("Robin", "Hiking", "group-1")))
        assertNull(ConversationMatch.strength(known, message("Morgan", "Hiking", "group-1")))
        assertNull("someone else with that name", ConversationMatch.strength(known, message("Robin", null, "robin-2")))
        assertNull("groups not asked for",
            ConversationMatch.strength(known.copy(includeGroups = false), message("Robin", "Hiking", "group-1")))
        assertNull("a group's own rule", ConversationMatch.strength(
            known.copy(conversationIsGroup = true), message("Robin", "Hiking", "group-1")))
    }
}
