package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Finding 12: a same-name chat with a different key must not lend its group label. */
class FullTestKnownConversationTest {
    private val group = ConversationRef("com.whatsapp", "Family", key = "key-group", isGroup = true)
    private val person = ConversationRef("com.whatsapp", "Family", key = "key-person", isGroup = false)
    private val legacy = ConversationRef("com.whatsapp", "Family", key = null, isGroup = true)

    private fun rule(key: String?, name: String?) = AppRule(pkg = "com.whatsapp", label = "Family",
        conversationKey = key, conversationName = name)

    @Test
    fun `key decides first`() {
        assertEquals(person, knownConversation(rule("key-person", "Family"), listOf(group, person)))
        assertEquals(group, knownConversation(rule("key-group", "Family"), listOf(person, group)))
    }

    @Test
    fun `different keys never match by name`() {
        assertNull(knownConversation(rule("key-other", "Family"), listOf(group, person)))
    }

    @Test
    fun `name decides only when one side has no key`() {
        assertEquals(legacy, knownConversation(rule("key-other", "Family"), listOf(group, legacy)))
        assertEquals(group, knownConversation(rule(null, "family!"), listOf(group)))
    }

    @Test
    fun `other apps and plain app rules never match`() {
        assertNull(knownConversation(rule("key-group", "Family").copy(pkg = "org.telegram"), listOf(group)))
        assertNull(knownConversation(AppRule(pkg = "com.whatsapp", label = "WhatsApp"), listOf(group)))
    }
}
