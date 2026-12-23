package top.maary.darkbag.composition

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import top.maary.darkbag.models.AngleGuidance
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Pure IMU math for computing display-relative pitch/roll angles and target alignment.
 */
object CompositionAngleMath {

    data class TiltSample(
        val pitchDeg: Float,
        val rollDeg: Float,
        val normDx: Float,
        val normDy: Float
    )

    /**
     * Converts a gravity (or smoothed accelerometer) vector `(gx, gy, gz)` into display-relative
     * pitch & roll angles.
     *
     * Pitch convention:
     * - Upright vertical (`gx=0, gy=+9.8, gz=0` at ROTATION_0) -> `pitchDeg = 0°`, `rollDeg = 0°`
     * - Flat-lay facing down (`gx=0, gy=0, gz=+9.8`) -> `pitchDeg = -90°`
     * - 45° downward tilt (`gx=0, gy=+6.9, gz=+6.9`) -> `pitchDeg = -45°`
     * - Upward low-angle (`gx=0, gy=+9.4, gz=-2.8`) -> `pitchDeg ≈ +16.6°`
     */
    fun computeTilt(gx: Float, gy: Float, gz: Float, displayRotation: Int): TiltSample {
        val (dx, dy) = when (displayRotation) {
            Surface.ROTATION_90 -> -gy to gx
            Surface.ROTATION_180 -> -gx to -gy
            Surface.ROTATION_270 -> gy to -gx
            else -> gx to gy
        }
        val planar = hypot(dx, dy)
        val gMag = hypot(planar, gz).coerceAtLeast(0.001f)
        val pitchDeg = Math.toDegrees(atan2((-gz).toDouble(), planar.toDouble())).toFloat()
        val rollDeg = Math.toDegrees(atan2(dx.toDouble(), dy.toDouble())).toFloat()
        val normDx = (dx / gMag).coerceIn(-1f, 1f)
        val normDy = (dy / gMag).coerceIn(-1f, 1f)
        return TiltSample(
            pitchDeg = pitchDeg,
            rollDeg = rollDeg,
            normDx = normDx,
            normDy = normDy
        )
    }

    fun isAligned(sample: TiltSample, guidance: AngleGuidance): Boolean {
        val pitchOk = abs(sample.pitchDeg - guidance.targetPitchDeg) <= guidance.toleranceDeg
        if (guidance.isFlatLay) {
            return pitchOk
        }
        val rollOk = abs(sample.rollDeg - guidance.targetRollDeg) <= guidance.rollToleranceDeg
        return pitchOk && rollOk
    }
}

/**
 * Lifecycle-aware gravity/accelerometer listener for live composition pitch/roll guidance.
 * Safely no-ops on devices or test environments without gravity/accelerometer sensors.
 */
class CompositionAngleMonitor(
    context: Context,
    private val displayRotationProvider: () -> Int,
    private val onSample: (CompositionAngleMath.TiltSample) -> Unit
) {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val sensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private var isRunning = false
    private var hasSmooth = false
    private var smoothX = 0f
    private var smoothY = 0f
    private var smoothZ = 0f

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val x = event.values[0]
            val y = event.values[1]
            val z = event.values[2]
            if (!hasSmooth) {
                smoothX = x
                smoothY = y
                smoothZ = z
                hasSmooth = true
            } else {
                smoothX += FILTER_ALPHA * (x - smoothX)
                smoothY += FILTER_ALPHA * (y - smoothY)
                smoothZ += FILTER_ALPHA * (z - smoothZ)
            }
            val sample = CompositionAngleMath.computeTilt(
                gx = smoothX,
                gy = smoothY,
                gz = smoothZ,
                displayRotation = displayRotationProvider()
            )
            onSample(sample)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    fun start() {
        if (isRunning) return
        val sm = sensorManager ?: return
        val targetSensor = sensor ?: return
        hasSmooth = false
        isRunning = sm.registerListener(listener, targetSensor, SensorManager.SENSOR_DELAY_UI)
    }

    fun stop() {
        if (!isRunning) return
        isRunning = false
        hasSmooth = false
        sensorManager?.unregisterListener(listener)
    }

    companion object {
        private const val FILTER_ALPHA = 0.2f
    }
}
