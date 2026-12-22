package com.hilight.studio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationAccessTest {
    private val pkg = "com.hilight.studio"

    @Test fun ownComponentAmongOthersIsEnabled() {
        assertTrue(listenerEnabled("com.a/.L:$pkg/$pkg.NotificationTrigger:com.b/com.b.X", pkg))
        assertTrue(listenerEnabled("$pkg/.NotificationTrigger", pkg))
    }

    @Test fun packageThatOnlyStartsWithOursIsNotEnabled() {
        assertFalse(listenerEnabled("$pkg.other/$pkg.other.Listener", pkg))
        assertFalse(listenerEnabled("x$pkg/.L", pkg))
    }

    @Test fun ourPackageAppearingOnlyInAnotherAppsClassNameIsNotEnabled() {
        assertFalse(listenerEnabled("com.other/$pkg.Listener", pkg))
    }

    @Test fun absentOrEmptyIsNotEnabled() {
        assertFalse(listenerEnabled(null, pkg))
        assertFalse(listenerEnabled("", pkg))
    }
}
