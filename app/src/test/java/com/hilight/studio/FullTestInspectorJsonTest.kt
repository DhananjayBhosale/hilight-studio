package com.hilight.studio

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullTestInspectorJsonTest {
    private val tricky = "Quote \" back\\slash\nnew line \u0001 ctrl 🎉 emoji"
    private val peek = MessageInfo(pkg = "com.example.chat", notifKey = "k", title = tricky,
        text = "SECRET MESSAGE TEXT", sender = "Robin", conversationTitle = null)

    @Test
    fun `shown titles survive escaping exactly and message text never appears`() {
        val json = peeksToJson(listOf(peek), "note", includeTitles = true)
        val parsed = JSONObject(json).getJSONArray("peeks").getJSONObject(0)
        assertEquals(tricky, parsed.getString("title"))
        assertFalse(json.contains("SECRET MESSAGE TEXT"))
        assertFalse(parsed.has("text"))
    }

    @Test
    fun `hidden titles are replaced and still never leak text`() {
        val json = peeksToJson(listOf(peek), "note")
        val parsed = JSONObject(json)
        assertEquals(HIDDEN_TITLE, parsed.getJSONArray("peeks").getJSONObject(0).getString("title"))
        assertFalse(json.contains("SECRET"))
        assertFalse(json.contains("back\\\\slash"))
        assertEquals(1, parsed.getInt("count"))
    }

    @Test
    fun `an empty list is valid JSON`() {
        val parsed = JSONObject(peeksToJson(emptyList(), "n"))
        assertEquals(0, parsed.getInt("count"))
        assertTrue(parsed.getJSONArray("peeks").length() == 0)
    }
}
