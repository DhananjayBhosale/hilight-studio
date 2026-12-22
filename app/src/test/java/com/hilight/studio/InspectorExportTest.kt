package com.hilight.studio

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InspectorExportTest {

    private fun peek(title: String?) = MessageInfo(pkg = "com.example.shop", title = title)

    @Test
    fun `titles are hidden in the export unless the user shows them`() {
        // C-21: for apps that aren't chats the title is often the message itself.
        val hidden = JSONObject(peeksToJson(listOf(peek("Your code is 123456")), "note"))
        assertEquals(HIDDEN_TITLE, hidden.getJSONArray("peeks").getJSONObject(0).getString("title"))

        val shown = JSONObject(peeksToJson(listOf(peek("Your code is 123456")), "note", includeTitles = true))
        assertEquals("Your code is 123456", shown.getJSONArray("peeks").getJSONObject(0).getString("title"))

        val none = JSONObject(peeksToJson(listOf(peek(null)), "note"))
        assertTrue(none.getJSONArray("peeks").getJSONObject(0).isNull("title"))
    }
}
