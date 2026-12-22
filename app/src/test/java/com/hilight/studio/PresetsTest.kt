package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Test

class PresetsTest {
    private val red = Ambient(pattern = Pattern.SOLID, color = 0xFFFF1744.toInt())
    private val blue = Ambient(pattern = Pattern.BREATHE, color = 0xFF2979FF.toInt())

    @Test
    fun `an unnamed preset takes the first free number, not the count`() {
        val nameOf = { n: Int -> "Preset $n" }
        assertEquals("Preset 1", nextFreePresetName(emptyList(), nameOf))
        // Preset 1 was deleted: the count plus one would have replaced Preset 3.
        assertEquals("Preset 1", nextFreePresetName(listOf("Preset 2", "Preset 3"), nameOf))
        assertEquals("Preset 3", nextFreePresetName(listOf("Preset 1", "Preset 2", "Night"), nameOf))
    }

    @Test
    fun `import keeps both looks when a name is already used`() {
        val merged = mergePresets(listOf(Preset("Evening", red)), listOf(Preset("Evening", blue), Preset("Party", blue)))
        assertEquals(
            listOf(Preset("Evening", red), Preset("Evening (2)", blue), Preset("Party", blue)),
            merged,
        )
    }

    @Test
    fun `importing the same file twice adds nothing the second time`() {
        val file = listOf(Preset("Evening", blue), Preset("Party", red))
        val once = mergePresets(listOf(Preset("Evening", red)), file)
        assertEquals(once, mergePresets(once, file))
    }

    @Test
    fun `two looks with one name inside a file are both kept`() {
        val merged = mergePresets(emptyList(), listOf(Preset("Evening", red), Preset("Evening", blue)))
        assertEquals(listOf(Preset("Evening", red), Preset("Evening (2)", blue)), merged)
    }
}
