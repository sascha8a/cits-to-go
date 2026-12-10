package org.opentrafficmap.citstogo.gnss

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Turns raw phone sensor values into world-frame quantities. [r] is the row-major rotation matrix from the device
 * frame to the world frame (x east, y north, z up) as the platform's rotation vector defines it. Pure, so that it can be
 * tested without a device.
 */
internal object MotionGeometry {
    /** Rotation matrix from the first three (optionally four) components of a rotation-vector sensor event. */
    fun rotationMatrix(x: Double, y: Double, z: Double, w: Double? = null): DoubleArray {
        val qw = w ?: sqrt((1.0 - x * x - y * y - z * z).coerceAtLeast(0.0))
        return doubleArrayOf(
            1 - 2 * (y * y + z * z), 2 * (x * y - z * qw), 2 * (x * z + y * qw),
            2 * (x * y + z * qw), 1 - 2 * (x * x + z * z), 2 * (y * z - x * qw),
            2 * (x * z - y * qw), 2 * (y * z + x * qw), 1 - 2 * (x * x + y * y),
        )
    }

    /** Rotation about the vertical axis, clockwise seen from above, from the gyroscope's device-frame rates. */
    fun yawRateClockwise(gx: Double, gy: Double, gz: Double, r: DoubleArray): Double =
        -(gx * r[6] + gy * r[7] + gz * r[8])

    /** East and north components of an acceleration given in the device frame. */
    fun worldHorizontal(ax: Double, ay: Double, az: Double, r: DoubleArray): Pair<Double, Double> =
        Pair(r[0] * ax + r[1] * ay + r[2] * az, r[3] * ax + r[4] * ay + r[5] * az)

    /**
     * Compass direction in degrees of the axis of the phone that points forward in a car: its top edge while the
     * phone lies flat, its back (the camera side) while it stands upright in a mount.
     */
    fun forwardAzimuthDeg(r: DoubleArray): Double {
        val flat = abs(r[8]) > FLAT_THRESHOLD
        val east = if (flat) r[1] else -r[2]
        val north = if (flat) r[4] else -r[5]
        return (Math.toDegrees(atan2(east, north)) + 360.0) % 360.0
    }

    private const val FLAT_THRESHOLD = 0.7071
}
