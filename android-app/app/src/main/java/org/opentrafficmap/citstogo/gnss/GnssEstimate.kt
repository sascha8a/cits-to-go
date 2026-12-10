package org.opentrafficmap.citstogo.gnss

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

internal const val METRES_PER_DEGREE = 111_320.0
private const val NANOS_PER_SECOND = 1_000_000_000.0
private const val NANOS_PER_MILLI = 1_000_000L
private const val MAX_EXTRAPOLATION_S = 3.0

/**
 * The position every part of the app uses. Sigmas are standard deviations (per axis for the position); the `95`
 * properties are what ETSI confidence fields want.
 */
data class GnssEstimate(
    val latitude: Double,
    val longitude: Double,
    val horizontalSigmaM: Double,
    val altitudeM: Double? = null,
    val verticalSigmaM: Double? = null,
    val speedMps: Double? = null,
    val speedSigmaMps: Double? = null,
    /** Course over ground, held while standing. */
    val headingDeg: Double? = null,
    val headingSigmaDeg: Double? = null,
    /** The instant this estimate describes. */
    val utcMs: Long,
    val elapsedNanos: Long,
    /** When the latest accepted fix was measured; [ageMs] counts from here. */
    val fixElapsedNanos: Long,
    val provider: GnssProvider,
    val mock: Boolean = false,
    /** Null unless an external receiver says how the fix was obtained. */
    val fixType: FixType? = null,
    /** Rotation about the vertical axis in degrees per second, clockwise; only with a gyroscope in the filter. */
    val yawRateDegPerS: Double? = null,
    /** False when smoothing is switched off: this is then the fix itself, and it is not extrapolated. */
    val smoothed: Boolean = true,
    /** How fast the uncertainty grows without fixes, in m²/s³. */
    val processNoise: Double = 0.0,
) {
    val latitudeE7: Int get() = (latitude * 10_000_000.0).roundToInt().coerceIn(-900_000_000, 900_000_000)
    val longitudeE7: Int get() =
        (longitude * 10_000_000.0).roundToLong().coerceIn(-1_800_000_000L, 1_800_000_000L).toInt()

    /** Whether the heading is good enough to draw: known, and within 45 degrees (one standard deviation). */
    val headingUsable: Boolean get() = headingDeg != null && (headingSigmaDeg ?: 0.0) <= 45.0

    val horizontal68M: Double get() = Confidence.radius68(horizontalSigmaM)
    val horizontal95M: Double get() = Confidence.radius95(horizontalSigmaM)
    val vertical95M: Double? get() = verticalSigmaM?.let(Confidence::value95)
    val speed95Mps: Double? get() = speedSigmaMps?.let(Confidence::value95)
    val heading95Deg: Double? get() = headingSigmaDeg?.let(Confidence::value95)

    /** The ETSI position accuracy indicator: 95 % within 5 m. */
    val positionAccurate: Boolean get() = horizontal95M <= 5.0

    fun ageMs(nowElapsedNanos: Long): Long = (nowElapsedNanos - fixElapsedNanos) / NANOS_PER_MILLI

    /** Extrapolates to [nowElapsedNanos]; movement stops 3 s after the last fix while the uncertainty keeps growing. */
    fun predictAt(nowElapsedNanos: Long): GnssEstimate {
        val seconds = (nowElapsedNanos - elapsedNanos) / NANOS_PER_SECOND
        if (!smoothed || seconds <= 0.0) return this
        val sinceFix = (elapsedNanos - fixElapsedNanos) / NANOS_PER_SECOND
        val moving = seconds.coerceAtMost((MAX_EXTRAPOLATION_S - sinceFix).coerceAtLeast(0.0))
        val distance = (speedMps ?: 0.0) * moving
        val heading = Math.toRadians(headingDeg ?: 0.0)
        val north = if (headingDeg == null) 0.0 else distance * cos(heading)
        val east = if (headingDeg == null) 0.0 else distance * sin(heading)
        val velocityError = (speedSigmaMps ?: 0.0) * seconds
        return copy(
            latitude = latitude + north / METRES_PER_DEGREE,
            longitude = longitude + east / (METRES_PER_DEGREE * cos(Math.toRadians(latitude))),
            horizontalSigmaM = sqrt(
                horizontalSigmaM * horizontalSigmaM + velocityError * velocityError +
                    processNoise * seconds * seconds * seconds / 3.0,
            ),
            utcMs = utcMs + (seconds * 1_000.0).roundToLong(),
            elapsedNanos = nowElapsedNanos,
        )
    }
}

/** Distance over the ground in metres. */
fun GnssEstimate.distanceTo(other: GnssEstimate): Double = hypot(
    (other.latitude - latitude) * METRES_PER_DEGREE,
    (other.longitude - longitude) * METRES_PER_DEGREE * cos(Math.toRadians(latitude)),
)
