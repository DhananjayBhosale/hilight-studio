package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** A new rule starts with a colour no other rule shows, so rules can be told apart unedited. */
class NewRuleColourTest {

    private fun rule(pkg: String, color: Int = AppRule(pkg = "x", label = "x").color) =
        AppRule(pkg = pkg, label = pkg, color = color)

    @Test
    fun `the first rule keeps the colour every rule used to start with`() {
        assertEquals(AppRule(pkg = "x", label = "x").color, nextRuleColour(emptyList()))
    }

    @Test
    fun `each new rule takes a colour no earlier rule shows`() {
        val rules = mutableListOf<AppRule>()
        repeat(NEW_RULE_COLOURS.size) { i ->
            rules += nextWholeAppRule("com.app$i", "App $i", rules)!!
        }
        assertEquals(NEW_RULE_COLOURS, rules.map { it.color })
    }

    @Test
    fun `a colour freed by a deleted or recoloured rule is taken again first`() {
        val green = rule("a", NEW_RULE_COLOURS[0])
        val purple = rule("c", NEW_RULE_COLOURS[2])
        assertEquals(NEW_RULE_COLOURS[1], nextRuleColour(listOf(green, purple)))
    }

    @Test
    fun `once every colour is taken the least used one comes next`() {
        val all = NEW_RULE_COLOURS.mapIndexed { i, c -> rule("app$i", c) }
        val secondCyan = rule("again", NEW_RULE_COLOURS[1])
        // Green is the first of the colours used once.
        assertEquals(NEW_RULE_COLOURS[0], nextRuleColour(all + secondCyan))
        assertEquals(NEW_RULE_COLOURS[2], nextRuleColour(all + secondCyan + rule("g2", NEW_RULE_COLOURS[0])))
    }

    @Test
    fun `a gradient takes both of its ends`() {
        val purpleToGreen = rule("a", NEW_RULE_COLOURS[2])
            .copy(pattern = Pattern.GRADIENT, look = Ambient(secondColor = NEW_RULE_COLOURS[0]))
        assertEquals(NEW_RULE_COLOURS[1], nextRuleColour(listOf(purpleToGreen)))
    }

    @Test
    fun `rules that make their own colours take none from the list`() {
        val stored = NEW_RULE_COLOURS[0]
        val ownColours = listOf(
            rule("random", stored).copy(randomColor = true),
            rule("icon", stored).copy(useAppColor = true),
            rule("rainbow", stored).copy(pattern = Pattern.RAINBOW),
            rule("random-pattern", stored).copy(pattern = Pattern.RANDOM),
            rule("per-led", stored).copy(pattern = Pattern.CUSTOM),
        )
        assertEquals(stored, nextRuleColour(ownColours))
    }

    @Test
    fun `a custom colour outside the list takes nothing from it`() {
        assertEquals(NEW_RULE_COLOURS[0], nextRuleColour(listOf(rule("custom", 0xFF123456.toInt()))))
    }

    @Test
    fun `a second rule for the same app differs from the first`() {
        val first = nextWholeAppRule("com.example", "Example", emptyList())!!
        val second = nextWholeAppRule("com.example", "Example", listOf(first))!!
        assertNotEquals(first.color, second.color)
    }

    @Test
    fun `every starting colour is one of the picker's swatches`() {
        // So the editor opens with a swatch selected and TalkBack has a colour name to read.
        assertEquals(PRESET_COLORS.toSet(), NEW_RULE_COLOURS.toSet())
        assertEquals(NEW_RULE_COLOURS.size, NEW_RULE_COLOURS.toSet().size)
    }

    @Test
    fun `a copied rule keeps the look it was copied from`() {
        val source = rule("source", NEW_RULE_COLOURS[3])
        assertEquals(source.color, copyWholeAppRule(source, "com.target", "Target").color)
    }
}
