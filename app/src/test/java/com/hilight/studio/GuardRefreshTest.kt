package com.hilight.studio

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Review 6 #2 (StackedGuard, StackedFrame): under screen-off-only with the screen on the shown
 * reason stays SCREEN_ON, so turning Battery Saver on never sent anything and a camera rule kept
 * lighting. Store's guard re-check now uses [guardRefresh] against the permissions its last send
 * planned with, and the document the resulting send builds comes from [OutputComposer].
 */
class GuardRefreshTest {

    private val screenOnly = GuardState(screenOffOnly = true, screenOn = true)
    private val camera = PrivacyRule(activity = PrivacyActivity.CAMERA, color = 0xFFFF0000.toInt())

    /** Store after a send planned with [guards]: what it shows and the permissions it planned. */
    private class Shown(guards: GuardState) {
        var reason: Suppression? = guards.suppression()
        var planned: GuardPermissions? = guards.permissions()
        private val composer = OutputComposer()
        private var revision = 0L

        /** One re-check, as Store.refreshSuppression runs it, and the document it sends, if any. */
        fun refresh(guards: GuardState, armOnRelease: Boolean = false, rules: List<PrivacyRule>):
            Pair<GuardRefresh, JSONObject?> {
            val action = guardRefresh(reason, planned, guards, armOnRelease)
            if (action == GuardRefresh.NONE) return action to null
            reason = guards.suppression()
            val plan = composer.plan(inputs(guards, rules), action == GuardRefresh.SEND_AND_ARM)
            planned = plan.inputs.guards.permissions()
            return action to JSONObject(composer.document(plan, 0L, ++revision, null))
        }

        private fun inputs(guards: GuardState, rules: List<PrivacyRule>) = OutputInputs(
            master = true, alert = null, alertIsPreview = false, alertSource = null,
            alertUntilElapsed = 0L, foreground = null, guards = guards, priority = 0,
            ambient = Ambient(), ambientTimeoutMs = 30_000, dim = 1f, privacyRules = rules,
            nowElapsed = 1_000L,
        )
    }

    @Test
    fun `Battery Saver behind an unchanged SCREEN_ON stops privacy output, and lifting it restores it`() {
        val shown = Shown(screenOnly)
        val rules = listOf(camera)
        val saver = screenOnly.copy(powerSaveMode = true)
        assertEquals("the reason doesn't change", Suppression.SCREEN_ON, saver.suppression())

        val (on, offDoc) = shown.refresh(saver, rules = rules)
        assertEquals(GuardRefresh.SEND, on)
        assertFalse(offDoc!!.getBoolean("privacyOutputEnabled"))
        assertFalse(offDoc.getBoolean("privacyObserverEnabled"))
        assertEquals(GuardRefresh.NONE, shown.refresh(saver, rules = rules).first)

        val (off, onDoc) = shown.refresh(screenOnly, rules = rules)
        assertEquals(GuardRefresh.SEND, off)
        assertTrue(onDoc!!.getBoolean("privacyOutputEnabled"))
        assertTrue(onDoc.getBoolean("privacyObserverEnabled"))
    }

    @Test
    fun `quiet hours and the battery level behind SCREEN_ON send as well, never armed`() {
        for (hidden in listOf(
            screenOnly.copy(quietEnabled = true, inQuietWindow = true),
            screenOnly.copy(batteryPct = 5),
            screenOnly.copy(faceDownOnly = true, faceDown = false),
        )) {
            val shown = Shown(screenOnly)
            assertEquals(hidden.toString(), GuardRefresh.SEND,
                shown.refresh(hidden, armOnRelease = true, rules = emptyList()).first)
            assertEquals(hidden.toString(), GuardRefresh.SEND,
                shown.refresh(screenOnly, armOnRelease = true, rules = emptyList()).first)
        }
    }

    @Test
    fun `nothing is sent when no reason or permission changed`() {
        val shown = Shown(screenOnly)
        assertEquals(GuardRefresh.NONE, shown.refresh(screenOnly, armOnRelease = true, rules = emptyList()).first)
    }

    @Test
    fun `only the reason clearing arms, and only when asked to`() {
        assertEquals(GuardRefresh.SEND_AND_ARM,
            Shown(screenOnly).refresh(GuardState(screenOffOnly = true), armOnRelease = true, rules = emptyList()).first)
        assertEquals(GuardRefresh.SEND,
            Shown(screenOnly).refresh(GuardState(screenOffOnly = true), rules = emptyList()).first)
    }

    @Test
    fun `a change the last send already planned with is not sent again`() {
        // Store records the permissions of every send, so a guard change some other send already
        // carried (and a change back before the next re-check) is judged against what was sent.
        val saver = screenOnly.copy(powerSaveMode = true)
        assertEquals(GuardRefresh.NONE, guardRefresh(Suppression.SCREEN_ON, saver.permissions(), saver, false))
        assertEquals(GuardRefresh.SEND, guardRefresh(Suppression.SCREEN_ON, saver.permissions(), screenOnly, false))
    }
}
