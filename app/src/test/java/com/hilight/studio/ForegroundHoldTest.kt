package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "While open" holds follow edits to their rule (correctness bug hunt, 9 Dec). */
class ForegroundHoldTest {
    private val red = AppRule(pkg = "*", label = "Any app", trigger = Trigger.FOREGROUND, color = 0xFFFF0000.toInt())

    @Test fun `a new app takes a hold`() =
        assertTrue(foregroundHoldNeedsUpdate(null, null, "com.example", red))

    @Test fun `the same app with the same rule keeps its hold and its random colour`() =
        assertFalse(foregroundHoldNeedsUpdate("com.example", red, "com.example", red.copy()))

    @Test fun `editing the rule of the app in front takes effect without switching apps`() {
        // ForegroundWatcher re-evaluates the same package after an edit; the store used to drop it
        // because only the package was compared.
        val blue = red.copy(color = 0xFF2962FF.toInt())
        assertTrue(foregroundHoldNeedsUpdate("com.example", red, "com.example", blue))
        assertTrue(foregroundHoldNeedsUpdate("com.example", red, "com.example", red.copy(pattern = Pattern.STROBE)))
    }

    @Test fun `a different rule for the same app takes over`() =
        assertTrue(foregroundHoldNeedsUpdate("com.example", red, "com.example", red.copy(pkg = "com.example", label = "Example")))
}
