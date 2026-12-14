package com.example.gplusmobile

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import kotlin.math.abs

internal class GyroPointer(
    private val sensors: SensorManager,
    private val rotation: () -> Int,
    private val move: (x: Int, y: Int) -> Unit,
) : SensorEventListener {
    private val motion = PointerMotion()
    private val gyroscope = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    val available get() = gyroscope != null
    var active = false
        private set

    fun start(): Boolean {
        val sensor = gyroscope ?: return false
        motion.reset()
        active = sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
        return active
    }

    fun stop() {
        if (!active) return
        active = false
        sensors.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!active) return
        val sample = motion.sample(event.timestamp, event.values[0], event.values[1], rotation())
        if (sample != null) move(sample.x, sample.y)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

internal class PointerMotion {
    data class Move(val x: Int, val y: Int)

    private var timestamp = 0L
    private var lastReport = 0L
    private var lastRotation = Surface.ROTATION_0
    private var pendingX = 0.0
    private var pendingY = 0.0

    fun reset() {
        timestamp = 0
        lastReport = 0
        pendingX = 0.0
        pendingY = 0.0
    }

    fun sample(now: Long, gyroX: Float, gyroY: Float, rotation: Int): Move? {
        val elapsed = now - timestamp
        if (timestamp == 0L || elapsed <= 0L || elapsed > 100_000_000L ||
            rotation != lastRotation || !gyroX.isFinite() || !gyroY.isFinite()
        ) {
            reset()
            timestamp = now
            lastReport = now
            lastRotation = rotation
            return null
        }
        timestamp = now
        val x = deadZone(gyroX)
        val y = deadZone(gyroY)
        val scale = elapsed / 1_000_000_000.0 * 850.0
        when (rotation) {
            Surface.ROTATION_90 -> {
                pendingX += x * scale
                pendingY -= y * scale
            }
            Surface.ROTATION_180 -> {
                pendingX += y * scale
                pendingY += x * scale
            }
            Surface.ROTATION_270 -> {
                pendingX -= x * scale
                pendingY += y * scale
            }
            else -> {
                pendingX -= y * scale
                pendingY -= x * scale
            }
        }
        if (now - lastReport < 16_000_000L) return null
        val dx = pendingX.toInt().coerceIn(-127, 127)
        val dy = pendingY.toInt().coerceIn(-127, 127)
        if (dx == 0 && dy == 0) return null
        // Keep sub-pixel movement and discard backlog from a very fast turn.
        pendingX = if (abs(pendingX) >= 128) 0.0 else pendingX - dx
        pendingY = if (abs(pendingY) >= 128) 0.0 else pendingY - dy
        lastReport = now
        return Move(dx, dy)
    }

    private fun deadZone(value: Float) = if (abs(value) < 0.05f) 0f else value
}
