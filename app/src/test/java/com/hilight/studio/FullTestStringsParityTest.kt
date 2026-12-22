package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Every English string has a Japanese one with the same placeholders. */
class FullTestStringsParityTest {
    private val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
    private val placeholder = Regex("%(\\d+\\$)?[-#+ 0,(]*\\d*(\\.\\d+)?[sdfxXc%]")

    private fun load(dir: String): Map<String, List<String>> {
        val out = mutableMapOf<String, List<String>>()
        File(res, dir).listFiles { f -> f.name.startsWith("strings") && f.name.endsWith(".xml") }!!.forEach { f ->
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
            val strings = doc.getElementsByTagName("string")
            for (i in 0 until strings.length) {
                val e = strings.item(i) as org.w3c.dom.Element
                if (e.getAttribute("translatable") == "false") continue
                out[e.getAttribute("name")] = listOf(e.textContent)
            }
            val plurals = doc.getElementsByTagName("plurals")
            for (i in 0 until plurals.length) {
                val e = plurals.item(i) as org.w3c.dom.Element
                val items = e.getElementsByTagName("item")
                out["plurals:" + e.getAttribute("name")] = (0 until items.length).map { items.item(it).textContent }
            }
        }
        return out
    }

    private fun args(texts: List<String>) = texts.flatMap { t -> placeholder.findAll(t).map { it.value }.filter { it != "%%" } }.toSortedSet()

    @Test
    fun `japanese covers every english string with matching placeholders`() {
        val en = load("values"); val ja = load("values-ja")
        val missing = en.keys - ja.keys
        assertTrue("missing in values-ja: $missing", missing.isEmpty())
        val extra = ja.keys - en.keys
        assertTrue("only in values-ja: $extra", extra.isEmpty())
        val mismatched = en.keys.filter { args(en[it]!!) != args(ja[it]!!) }
            .map { "$it en=${args(en[it]!!)} ja=${args(ja[it]!!)}" }
        assertEquals("placeholder mismatch", emptyList<String>(), mismatched)
    }

    @Test
    fun `one remembered chat is not counted as chats`() {
        val (one, other) = load("values")["plurals:setup_chats_remembered"]!!
        assertEquals("1 chat remembered on this device.", one.format(1))
        assertEquals("2 chats remembered on this device.", other.format(2))
    }
}
