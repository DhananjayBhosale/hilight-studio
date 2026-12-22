package com.hilight.studio

import android.app.PendingIntent
import android.content.ComponentName
import android.os.SystemClock
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Quick Settings tile: take the array over, or hand it back, without opening the app.
 *
 * When no renderer is connected a tap opens Setup rather than silently doing nothing, and after
 * auto-off a tap lights the main style again.
 */
class HiLightTile : TileService() {

    private val store by lazy { Store.get(this) }

    /** Lives only while the tile is listening (Quick Settings open with the tile on screen). */
    private var scope: CoroutineScope? = null

    /** One pending re-read, replaced on each open or tap and dropped on close, so they never stack (N-19). */
    private var refreshJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        stopWatching()                 // Android may start listening again without a stop between
        val listening = MainScope().also { scope = it }
        // Whatever changes the tile's inputs while it is shown re-renders it (NIT-12): a status read
        // that lands later, the switch, a guard, the look.
        listening.launch {
            combine(store.status, store.enabled, store.suppression, store.ambient) { _, _, _, _ -> }
                .collect { render() }
        }
        // Auto-off can pass while the panel is open, and it changes what a tap does.
        listening.launch {
            store.ambientWindowUntil.collectLatest { until ->
                render()
                val left = until - SystemClock.elapsedRealtime()
                if (left > 0) {
                    delay(left)
                    render()
                }
            }
        }
        store.refreshStatus()
        render()
        // the renderer connection is asynchronous, so re-read shortly after binding
        refreshSoon(900L)
    }

    override fun onStopListening() {
        stopWatching()
        super.onStopListening()
    }

    override fun onDestroy() {
        stopWatching()
        super.onDestroy()
    }

    private fun stopWatching() {
        scope?.cancel()
        scope = null
        refreshJob = null
    }

    /**
     * Fresh status reads after each delay, then the main-thread status the tile renders from. A
     * plain [Store.refreshStatus] can hand back a read less than a second old, which after a tap is
     * the one taken before the switch: the subtitle stayed "Auto-off" (NIT-12). The read runs off
     * the main thread, as the app's own poll does.
     */
    private fun refreshSoon(vararg delaysMs: Long) {
        val listening = scope ?: return
        refreshJob?.cancel()
        refreshJob = listening.launch {
            for (delayMs in delaysMs) {
                delay(delayMs)
                withContext(Dispatchers.IO) { store.prefetchStatus() }
                store.refreshStatus()
                render()
            }
        }
    }

    override fun onClick() {
        super.onClick()
        store.refreshStatus()
        when (tileTap(store.mainLightNow())) {
            TileTap.OPEN_SETUP -> {
                openSetup()
                return
            }
            TileTap.LIGHT_AGAIN -> store.pushCurrent()
            TileTap.TOGGLE -> store.setEnabled(!store.enabled.value)
        }
        render()
        // render() above still sees the renderer's status from before the switch, so after an
        // auto-off a fresh window kept reading "Auto-off" (NIT-12). Read it again once the renderer
        // has had time to apply the change, and once more in case it was slow.
        refreshSoon(600L, 1_500L)
    }

    private fun render() {
        val tile = qsTile ?: return
        // Uses the same connection test as the app's "Not connected", not the raw heartbeat (N-16).
        val light = store.mainLightNow()
        val on = store.enabled.value && light != MainLight.NOT_CONNECTED
        // Never UNAVAILABLE: this build hides unavailable third-party tiles entirely, and a tile the
        // user cannot even tap to find out why is worse than one that explains itself in the subtitle.
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        // A TileService is a Context of its own, so the strings come from getString rather than from
        // stringResource: there is no composition out here, and no Activity to borrow one from. The
        // panel calls onStartListening every time it opens, so a language change is picked up the
        // next time the tile is shown.
        tile.label = getString(R.string.tile_label)
        tile.subtitle = getString(
            tileSubtitle(light, store.suppression.value, store.ambient.value.pattern)
        )
        tile.updateTile()
    }

    private fun openSetup() {
        val pending = PendingIntent.getActivity(
            this, 0, openSetupIntent(this), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        startActivityAndCollapse(pending)
    }

    companion object {
        /** Nudges the tile to re-read state after the app changes something. */
        fun refresh(ctx: android.content.Context) {
            runCatching {
                requestListeningState(ctx, ComponentName(ctx, HiLightTile::class.java))
            }
        }
    }
}
