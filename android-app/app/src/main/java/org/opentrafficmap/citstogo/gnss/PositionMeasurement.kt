package org.opentrafficmap.citstogo.gnss

/** Everything the PoTi node consumes. The recording stores exactly these, so that a drive can be replayed. */
sealed interface PositionMeasurement {
    /** Monotonic time (`elapsedRealtimeNanos` clock) at which the measurement was taken. */
    val elapsedNanos: Long
}

/** How a fix was obtained; only external receivers report more than [Single]. */
enum class FixType { Single, Dgnss, RtkFloat, RtkFixed }

/**
 * Motion of the phone in the world frame, derived from the gyroscope and the rotation vector. [yawRateRadS] is the
 * rotation about the vertical axis, positive clockwise seen from above like a heading. The accelerations are the
 * gravity-free acceleration towards east, north and up.
 */
data class ImuSample(
    override val elapsedNanos: Long,
    val yawRateRadS: Float?,
    val eastAccelMps2: Float?,
    val northAccelMps2: Float?,
    val upAccelMps2: Float? = null,
) : PositionMeasurement

/**
 * The direction the phone's forward axis points to, in degrees clockwise from north as the compass sees it. It is
 * not the direction of travel: the filter estimates the angle between the two. The gravity values are the unit vector
 * pointing up in the phone's own frame, which tells how the phone is held.
 */
data class HeadingSample(
    override val elapsedNanos: Long,
    val azimuthDeg: Float,
    val accuracyDeg: Float?,
    val upX: Float? = null,
    val upY: Float? = null,
    val upZ: Float? = null,
) : PositionMeasurement

/** How the phone is being used: fixed to a vehicle or carried, and whether the user is looking at the Driver View. */
data class ContextSample(
    override val elapsedNanos: Long,
    val mounted: Boolean,
    val viewing: Boolean,
) : PositionMeasurement

data class SatelliteSample(override val elapsedNanos: Long, val summary: SatelliteSummary) : PositionMeasurement
