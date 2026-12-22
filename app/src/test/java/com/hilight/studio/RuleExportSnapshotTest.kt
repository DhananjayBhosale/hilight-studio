package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Test

/** A rules export never leaves an empty file behind (correctness bug hunt, 9 Dec). */
class RuleExportSnapshotTest {
    @Test fun `export writes the confirmed snapshot when it survived`() =
        assertEquals("snapshot", exportSnapshot("snapshot") { error("must not re-encode") })

    @Test fun `export after the activity was recreated writes the current rules, not an empty file`() =
        assertEquals("""{"rules":[]}""", exportSnapshot(null) { """{"rules":[]}""" })
}
