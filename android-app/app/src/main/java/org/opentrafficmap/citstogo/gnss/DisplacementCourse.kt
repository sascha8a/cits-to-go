package org.opentrafficmap.citstogo.gnss

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/**
 * The direction travelled, from where fixes lie relative to each other over a long enough straight stretch. Slow and
 * coarse, but it needs neither Doppler course nor steps, so it can settle a heading when nothing else does.
 */
internal class DisplacementCourse {
    data class Course(val courseDeg: Double, val sigmaDeg: Double)

    private class Point(val latitude: Double, val longitude: Double, val sigmaM: Double, val elapsedNanos: Long)

    private val points = ArrayList<Point>()

    /** Forget the stretch, for instance because a turn happened. */
    fun reset() = points.clear()

    fun add(latitude: Double, longitude: Double, sigmaM: Double, elapsedNanos: Long): Course? {
        val point = Point(latitude, longitude, sigmaM, elapsedNanos)
        val anchor = points.firstOrNull()
        if (anchor == null || elapsedNanos - anchor.elapsedNanos > MAX_DURATION_NANOS) {
            points.clear()
            points += point
            return null
        }
        points += point
        val east = east(anchor, point)
        val north = north(anchor, point)
        val length = hypot(east, north)
        val sigma = max(anchor.sigmaM, point.sigmaM)
        if (length < max(MIN_LENGTH_M, LENGTH_PER_SIGMA * sigma)) return null
        val straight = points.all {
            abs(east(anchor, it) * north - north(anchor, it) * east) / length <= max(2 * it.sigmaM, MAX_BEND * length)
        }
        val speed = length / ((point.elapsedNanos - anchor.elapsedNanos) / 1e9)
        points.clear()
        points += point
        if (!straight || speed < MIN_SPEED_MPS) return null
        val deviation = Math.toDegrees(atan(sqrt(2.0) * sigma / length)) * INFLATION
        return Course((Math.toDegrees(atan2(east, north)) + 360.0) % 360.0, max(deviation, MIN_SIGMA_DEG))
    }

    private fun east(from: Point, to: Point) =
        (to.longitude - from.longitude) * METRES_PER_DEGREE * cos(Math.toRadians(from.latitude))

    private fun north(from: Point, to: Point) = (to.latitude - from.latitude) * METRES_PER_DEGREE

    private companion object {
        const val MIN_LENGTH_M = 30.0
        const val LENGTH_PER_SIGMA = 4.0
        const val MAX_BEND = 0.15
        const val MIN_SPEED_MPS = 0.5
        const val MAX_DURATION_NANOS = 400_000_000_000L
        const val INFLATION = 1.5
        const val MIN_SIGMA_DEG = 10.0
    }
}
