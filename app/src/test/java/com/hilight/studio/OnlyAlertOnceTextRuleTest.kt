package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** An update marked "alert only once" may light a text rule the first post did not reach, once. */
class OnlyAlertOnceTextRuleTest {

    private val appRule = AppRule(pkg = "example.shop", label = "Shop")
    private val delivered = AppRule(pkg = "example.shop", label = "Shop", keyword = "delivered").copy(stableId = "delivered")
    private val delayed = AppRule(pkg = "example.shop", label = "Shop", keyword = "delayed").copy(stableId = "delayed")
    private val rules = listOf(delivered, delayed, appRule)

    private fun post(text: String, atMs: Long, onlyAlertOnce: Boolean = true) = MessageInfo(
        pkg = "example.shop", title = "Order", text = text, notifKey = "k", postTimeMs = atMs,
    ).copy(isOnlyAlertOnce = onlyAlertOnce)

    private fun next(info: MessageInfo, seen: ConversationMatch.SeenPost?, rules: List<AppRule> = this.rules) =
        ConversationMatch.nextSeen(info, seen, resolveNotificationRule(rules, info))

    @Test
    fun `an update that reaches a text rule lights it once`() {
        val placed = next(post("Placed", 1_000), null)
        assertNotNull(placed)
        assertNull("the app rule is not lit again", next(post("Packed", 2_000), placed))
        val arrived = next(post("Delivered", 3_000), placed)
        assertNotNull(arrived)
        assertNull("nor is the text rule", next(post("Delivered at 5 pm", 4_000), arrived))
    }

    @Test
    fun `each text rule gets its own flash, and going back to an earlier one stays dark`() {
        val late = next(post("Delayed", 1_000), null)
        val arrived = next(post("Delivered", 2_000), late)
        assertEquals(setOf("delayed", "delivered"), arrived?.textRules)
        assertNull(next(post("Delayed", 3_000), arrived))
    }

    @Test
    fun `a post that alerts again starts over`() {
        val arrived = next(post("Delivered", 1_000), null)
        val second = next(post("Delivered", 2_000, onlyAlertOnce = false), arrived)
        assertNotNull("Android alerts for it too", second)
        val third = next(post("Placed", 3_000, onlyAlertOnce = false), second)
        assertNotNull(next(post("Delivered", 4_000), third))
    }

    @Test
    fun `updates without a text rule stay dark`() {
        val seen = next(post("Placed", 1_000), null, listOf(appRule))
        assertNull(next(post("Delivered", 2_000), seen, listOf(appRule)))
        assertNull(next(post("Delivered", 2_000), seen, emptyList()))
    }

    @Test
    fun `an update with an older stamp does not let the first post fire again`() {
        val first = post("Placed", 5_000).copy(messageStampMs = 5_000)
        val seen = next(first, null)
        val updated = next(post("Delivered", 6_000).copy(messageStampMs = 4_000), seen)
        assertEquals(5_000L, updated?.stampMs)
        assertNull(next(first.copy(isOnlyAlertOnce = false), updated))
    }
}
