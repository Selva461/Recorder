package com.example.powerrecorder

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Turns sensor data into gesture events: shake, back tap, twist, flip face down / face up, and
 * a hand wave over the proximity sensor. Only the sensors the current gestures need are
 * registered, at the slowest rate that still works.
 *
 * Android pauses ordinary sensors while the screen is off. If the user opts in, a partial wake
 * lock keeps the processor awake so motion gestures also work with the screen off; that costs
 * noticeably more battery, so it is off by default.
 */
class MotionDetector(
    private val context: Context,
    private val handler: Handler,
    private val onEvent: (TriggerEvent) -> Unit,
) {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private var registered = false
    private var listenLock: PowerManager.WakeLock? = null

    // What is currently wanted.
    private var wantShake = false
    private var wantTap = false
    private var wantFlip = false

    // Accelerometer state.
    private val gravity = FloatArray(3)
    private var gravityReady = false
    private var lastLinear = 0f
    private var lastJoltAt = 0L
    private var lastTapAt = 0L
    private var faceDown: Boolean? = null
    private var flipCandidate: Boolean? = null
    private var flipCandidateSince = 0L

    // Gyroscope / proximity state.
    private var lastTwistAt = 0L
    private var nearSince = 0L
    private var lastWaveAt = 0L
    private var proximityRange = 5f

    fun hasSensor(type: Int): Boolean = sensors?.getDefaultSensor(type) != null

    /** Re-reads the settings and registers exactly what is needed. */
    fun update() {
        unregister()
        val s = sensors ?: return
        wantShake = AppSettings.needs(TriggerSource.SHAKE)
        wantTap = AppSettings.needs(TriggerSource.BACK_TAP)
        wantFlip = AppSettings.needs(TriggerSource.FLIP_DOWN) || AppSettings.needs(TriggerSource.FLIP_UP)
        val wantGyro = AppSettings.needsGyroscope()
        val wantProximity = AppSettings.needsProximity()
        val screenOff = AppSettings.motionScreenOff.value

        if (wantShake || wantTap || wantFlip) {
            // Taps are short spikes and need a faster rate; shake/flip are fine at the UI rate.
            val rate = if (wantTap) SensorManager.SENSOR_DELAY_GAME else SensorManager.SENSOR_DELAY_UI
            s.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { registered = s.registerListener(accel, it, rate, handler) || registered }
        }
        if (wantGyro) {
            s.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let {
                registered = s.registerListener(gyro, it, SensorManager.SENSOR_DELAY_UI, handler) || registered
            }
        }
        if (wantProximity) {
            // Prefer the wake-up variant when screen-off detection is on.
            val p = (if (screenOff) s.getDefaultSensor(Sensor.TYPE_PROXIMITY, true) else null)
                ?: s.getDefaultSensor(Sensor.TYPE_PROXIMITY)
            p?.let {
                proximityRange = minOf(it.maximumRange, 5f)
                registered = s.registerListener(proximity, it, SensorManager.SENSOR_DELAY_NORMAL, handler) || registered
            }
        }
        if (registered && screenOff) {
            listenLock = (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PowerRecorder:motion")
                .apply { setReferenceCounted(false); acquire(24 * 60 * 60 * 1000L) }
        }
    }

    fun release() = unregister()

    private fun unregister() {
        if (registered) {
            sensors?.unregisterListener(accel)
            sensors?.unregisterListener(gyro)
            sensors?.unregisterListener(proximity)
        }
        registered = false
        listenLock?.let { if (it.isHeld) it.release() }
        listenLock = null
        gravityReady = false
        faceDown = null
        flipCandidate = null
        nearSince = 0L
    }

    private val accel = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val x = e.values[0]; val y = e.values[1]; val z = e.values[2]
            val now = SystemClock.elapsedRealtime()
            val sens = AppSettings.shakeSensitivity.value

            if (!gravityReady) { gravity[0] = x; gravity[1] = y; gravity[2] = z; gravityReady = true }
            val a = 0.9f
            gravity[0] = a * gravity[0] + (1 - a) * x
            gravity[1] = a * gravity[1] + (1 - a) * y
            gravity[2] = a * gravity[2] + (1 - a) * z
            val lx = x - gravity[0]; val ly = y - gravity[1]; val lz = z - gravity[2]
            val linear = sqrt(lx * lx + ly * ly + lz * lz)

            if (wantShake) {
                val g = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
                if (g >= sens.shakeG && now - lastJoltAt > 300) {
                    lastJoltAt = now
                    onEvent(TriggerEvent.SHAKE)
                }
            }

            if (wantTap) {
                // A tap is a sharp, isolated spike mostly through the screen axis (z), starting
                // from stillness. Big all-round motion is a shake or a bump, not a tap.
                val isolated = lastLinear < 1.2f
                val throughBack = abs(lz) > sens.tapMs2 && abs(lz) > 1.5f * maxOf(abs(lx), abs(ly))
                if (isolated && throughBack && linear < sens.tapMs2 * 3 && now - lastTapAt > 120 && now - lastJoltAt > 800) {
                    lastTapAt = now
                    onEvent(TriggerEvent.BACK_TAP)
                }
            }
            lastLinear = linear

            if (wantFlip) {
                val gz = gravity[2]
                val candidate = when {
                    gz < -8.0f -> true   // screen facing the floor
                    gz > 6.0f -> false   // screen facing up
                    else -> null         // on its side / moving
                }
                if (candidate != null) {
                    if (candidate != flipCandidate) {
                        flipCandidate = candidate
                        flipCandidateSince = now
                    } else if (now - flipCandidateSince > 600 && faceDown != candidate) {
                        val before = faceDown
                        faceDown = candidate
                        // The first settled position is just the starting state, not a flip.
                        if (before != null) onEvent(if (candidate) TriggerEvent.FLIP_DOWN else TriggerEvent.FLIP_UP)
                    }
                }
            }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val gyro = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            // A wrist twist spins the phone fast around its long (y) axis.
            val gx = abs(e.values[0]); val gy = abs(e.values[1]); val gz = abs(e.values[2])
            val now = SystemClock.elapsedRealtime()
            if (gy > AppSettings.shakeSensitivity.value.twistRadS && gy > 1.5f * gx && gy > 1.5f * gz &&
                now - lastTwistAt > 400
            ) {
                lastTwistAt = now
                onEvent(TriggerEvent.TWIST)
            }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val proximity = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val now = SystemClock.elapsedRealtime()
            val near = e.values[0] < proximityRange
            if (near) {
                if (nearSince == 0L) nearSince = now
            } else if (nearSince > 0L) {
                // A wave covers the sensor briefly. Long coverage (pocket, call) is ignored.
                val covered = now - nearSince
                nearSince = 0L
                if (covered in 60..1500 && now - lastWaveAt > 250) {
                    lastWaveAt = now
                    onEvent(TriggerEvent.WAVE)
                }
            }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }
}
