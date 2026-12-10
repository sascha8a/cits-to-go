package org.opentrafficmap.citstogo.gnss

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler

/**
 * The only code that reads the gyroscope, linear acceleration and rotation vector for positioning. The rotation
 * vector turns the device-frame sensors into world-frame yaw rate and acceleration and supplies the compass
 * direction ([MotionGeometry]). Registered only while the node needs it. Confined to the thread of [handler].
 */
internal class AndroidMotionSource(context: Context, private val handler: Handler) : MotionSource, SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val gyroscope = manager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val linear = manager?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    private val rotation = manager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    private var onImu: ((ImuSample) -> Unit)? = null
    private var onHeading: ((HeadingSample) -> Unit)? = null
    private var matrix: DoubleArray? = null
    private var acceleration: FloatArray? = null
    private var lastHeadingNanos = 0L

    override fun available() = gyroscope != null && rotation != null

    override fun start(onImu: (ImuSample) -> Unit, onHeading: (HeadingSample) -> Unit) {
        stop()
        val manager = manager ?: return
        this.onImu = onImu
        this.onHeading = onHeading
        listOfNotNull(gyroscope, linear, rotation).forEach {
            manager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME, handler)
        }
    }

    override fun stop() {
        manager?.unregisterListener(this)
        onImu = null
        onHeading = null
        matrix = null
        acceleration = null
    }

    override fun onSensorChanged(event: SensorEvent) {
        val values = event.values
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                val r = MotionGeometry.rotationMatrix(
                    values[0].toDouble(), values[1].toDouble(), values[2].toDouble(),
                    values.getOrNull(3)?.toDouble(),
                )
                matrix = r
                if (event.timestamp - lastHeadingNanos >= HEADING_INTERVAL_NANOS) {
                    val accuracy = headingAccuracyDeg(event) ?: return
                    lastHeadingNanos = event.timestamp
                    onHeading?.invoke(
                        HeadingSample(
                            event.timestamp, MotionGeometry.forwardAzimuthDeg(r).toFloat(), accuracy,
                            // The bottom row of the rotation matrix is "up" seen from the phone.
                            r[6].toFloat(), r[7].toFloat(), r[8].toFloat(),
                        ),
                    )
                }
            }
            Sensor.TYPE_LINEAR_ACCELERATION -> acceleration = values.copyOf(3)
            Sensor.TYPE_GYROSCOPE -> {
                val r = matrix ?: return
                val a = acceleration
                val world = a?.let { MotionGeometry.worldHorizontal(it[0].toDouble(), it[1].toDouble(), it[2].toDouble(), r) }
                onImu?.invoke(
                    ImuSample(
                        elapsedNanos = event.timestamp,
                        yawRateRadS = MotionGeometry.yawRateClockwise(values[0].toDouble(), values[1].toDouble(), values[2].toDouble(), r).toFloat(),
                        eastAccelMps2 = world?.first?.toFloat(),
                        northAccelMps2 = world?.second?.toFloat(),
                        upAccelMps2 = a?.let { r[6] * it[0] + r[7] * it[1] + r[8] * it[2] }?.toFloat(),
                    ),
                )
            }
        }
    }

    /** Null while the platform calls the compass unreliable. */
    private fun headingAccuracyDeg(event: SensorEvent): Float? {
        val estimated = event.values.getOrNull(4)?.takeIf { it >= 0f }?.let { Math.toDegrees(it.toDouble()).toFloat() }
        return when (event.accuracy) {
            SensorManager.SENSOR_STATUS_UNRELIABLE -> null
            SensorManager.SENSOR_STATUS_ACCURACY_LOW -> maxOf(estimated ?: 0f, LOW_ACCURACY_DEG)
            SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> maxOf(estimated ?: 0f, MEDIUM_ACCURACY_DEG)
            else -> estimated ?: HIGH_ACCURACY_DEG
        }
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

    private companion object {
        const val HEADING_INTERVAL_NANOS = 200_000_000L
        const val HIGH_ACCURACY_DEG = 10f
        const val MEDIUM_ACCURACY_DEG = 20f
        const val LOW_ACCURACY_DEG = 45f
    }
}
