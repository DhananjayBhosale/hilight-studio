package com.hilight.studio

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.SystemClock
import android.util.Log

/** Sensor-framework adapter owned by [ForegroundWatcher]; classification itself stays JVM-testable. */
internal class FaceDownSensorTracker(
    context: Context,
    private val handler: Handler,
    private val onReading: (FaceDownState, Long) -> Unit,
) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val sensor = findSensor(manager)
    private val detector = FaceDownDetector()
    @Volatile private var running = false
    private var watchStartedElapsedMs = 0L
    private var lastSampleElapsedMs = 0L

    private val staleWatch = object : Runnable {
        override fun run() {
            if (!running) return
            val now = SystemClock.elapsedRealtime()
            if (isFaceDownWatchdogStale(watchStartedElapsedMs, lastSampleElapsedMs, now)) {
                watchStartedElapsedMs = 0L
                lastSampleElapsedMs = 0L
                detector.reset()
                onReading(FaceDownState.STALE, now)
            }
            handler.postDelayed(this, STALE_CHECK_MS)
        }
    }

    @Synchronized
    fun start() {
        if (running) return
        detector.reset()
        watchStartedElapsedMs = 0L
        lastSampleElapsedMs = 0L
        val selected = sensor
        if (manager == null || selected == null) {
            onReading(FaceDownState.UNAVAILABLE, SystemClock.elapsedRealtime())
            return
        }
        // Batched where the sensor has a hardware FIFO: it hands over its samples about every
        // 1.5 s instead of waking the CPU five times a second (C-11), well inside the 5 s stale
        // watchdog. A sensor without one (the Pixel's fused gravity sensor) can't batch, and asking
        // it to failed with BAD_VALUE on every start (OBS-10), so it gets plain updates instead.
        val latencyUs = faceDownReportLatencyUs(selected.fifoMaxEventCount)
        running = latencyUs > 0 && manager.registerListener(
            this,
            selected,
            SensorManager.SENSOR_DELAY_NORMAL,
            latencyUs,
            handler,
        )
        if (!running) {
            running = manager.registerListener(this, selected, SensorManager.SENSOR_DELAY_NORMAL, handler)
            if (running) logUnbatchedOnce(selected, refused = latencyUs > 0)
        }
        if (!running) {
            onReading(FaceDownState.UNAVAILABLE, SystemClock.elapsedRealtime())
            return
        }
        val now = SystemClock.elapsedRealtime()
        watchStartedElapsedMs = now
        onReading(FaceDownState.CHECKING, now)
        handler.postDelayed(staleWatch, STALE_CHECK_MS)
    }

    /** Unregister before the owner quits [handler]'s looper. */
    @Synchronized
    fun stop() {
        running = false
        manager?.unregisterListener(this)
        handler.removeCallbacks(staleWatch)
        detector.reset()
        watchStartedElapsedMs = 0L
        lastSampleElapsedMs = 0L
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!running || event.values.size < 3) return
        // SensorEvent timestamp bases have varied; use the same monotonic clock as Store's fences.
        val now = SystemClock.elapsedRealtime()
        lastSampleElapsedMs = now
        // A batch arrives at once, so the settling window reads each sample's own time.
        val takenAt = faceDownSampleElapsedMs(event.timestamp, SystemClock.elapsedRealtimeNanos(), now)
        onReading(
            detector.update(event.values[0], event.values[1], event.values[2], takenAt),
            now,
        )
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    companion object {
        private const val TAG = "HiLightFaceDown"
        private const val STALE_CHECK_MS = 1_000L

        @Volatile private var loggedUnbatched = false

        /** Says once per process why updates aren't batched; nothing is wrong with the fallback. */
        private fun logUnbatchedOnce(sensor: Sensor, refused: Boolean) {
            if (loggedUnbatched) return
            loggedUnbatched = true
            Log.i(TAG, if (refused) "batching refused by ${sensor.name}; using plain updates"
            else "${sensor.name} has no batching FIFO; using plain updates")
        }

        fun hasSensor(context: Context): Boolean =
            findSensor(context.getSystemService(SensorManager::class.java)) != null

        /** Prefer wake-up sensors so a screen-off orientation change can reach the foreground service. */
        private fun findSensor(manager: SensorManager?): Sensor? = manager?.let {
            it.getDefaultSensor(Sensor.TYPE_GRAVITY, true)
                ?: it.getDefaultSensor(Sensor.TYPE_ACCELEROMETER, true)
                ?: it.getDefaultSensor(Sensor.TYPE_GRAVITY, false)
                ?: it.getDefaultSensor(Sensor.TYPE_ACCELEROMETER, false)
        }
    }
}

/** Batching latency only for a sensor with a hardware FIFO to hold the batch; 0 asks for none. */
internal fun faceDownReportLatencyUs(fifoMaxEventCount: Int): Int =
    if (fifoMaxEventCount > 0) FACE_DOWN_MAX_REPORT_LATENCY_US else 0

internal const val FACE_DOWN_MAX_REPORT_LATENCY_US = 1_500_000
