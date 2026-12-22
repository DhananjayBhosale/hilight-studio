package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Finding 8: names kept out of prefs must stay bounded by the picker list they belong to. */
class UnsavedConversationsTest {

    private fun see(
        unsaved: UnsavedConversations,
        list: List<ConversationRef>,
        ref: ConversationRef,
        persistable: Boolean,
    ): List<ConversationRef> {
        unsaved.note(ref, persistable, list)
        // The same merge Store runs for every sighting.
        val merged = mergeConversation(list, ref)
        unsaved.prune(merged)
        return merged
    }

    @Test
    fun `301 distinct titles never keep more ids than the list has rows`() {
        val unsaved = UnsavedConversations()
        var list = emptyList<ConversationRef>()
        for (i in 1..301) {
            list = see(unsaved, list, ConversationRef("com.shop", "Order $i", lastSeenMs = i.toLong()), false)
        }

        assertEquals(ConversationRef.MAX_REMEMBERED, list.size)
        assertEquals(ConversationRef.MAX_REMEMBERED, unsaved.size)
        assertFalse(list.any { it.name == "Order 1" })
        // Every row still on the list stays out of prefs.
        assertTrue(list.none { unsaved.isSaved(it) })

        repeat(1_000) { i ->
            list = see(unsaved, list, ConversationRef("com.shop", "Promo $i", lastSeenMs = 1_000L + i), false)
        }
        assertEquals(ConversationRef.MAX_REMEMBERED, unsaved.size)
    }

    @Test
    fun `a renamed temporary title stays temporary and the old name is forgotten`() {
        val unsaved = UnsavedConversations()
        var list = see(unsaved, emptyList(), ConversationRef("com.app", "Your code is 1234", key = "k", lastSeenMs = 1), false)
        list = see(unsaved, list, ConversationRef("com.app", "Your code is 9876", key = "k", lastSeenMs = 2), false)

        assertEquals(1, list.size)
        assertEquals("Your code is 9876", list[0].name)
        assertFalse(unsaved.isSaved(list[0]))
        assertEquals("the old name's id went with its row", 1, unsaved.size)
    }

    @Test
    fun `a renamed saved chat stays saved`() {
        val unsaved = UnsavedConversations()
        var list = see(unsaved, emptyList(), ConversationRef("com.chat", "Sam", key = "k", lastSeenMs = 1), true)
        list = see(unsaved, list, ConversationRef("com.chat", "Sam (work)", key = "k", lastSeenMs = 2), false)

        assertTrue(unsaved.isSaved(list.single()))
        assertEquals(0, unsaved.size)
    }

    @Test
    fun `a temporary title seen later as a chat is promoted`() {
        val unsaved = UnsavedConversations()
        var list = see(unsaved, emptyList(), ConversationRef("com.app", "Team", lastSeenMs = 1), false)
        assertFalse(unsaved.isSaved(list.single()))
        list = see(unsaved, list, ConversationRef("com.app", "Team", lastSeenMs = 2), true)
        assertTrue(unsaved.isSaved(list.single()))
        assertEquals(0, unsaved.size)
    }
}
