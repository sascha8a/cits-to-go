package org.opentrafficmap.citstogo.gnss

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class GeoPoint(val latitude: Double, val longitude: Double)

/** The east/north block of a position covariance, in m². */
data class PositionCovariance(val eastEast: Double, val northNorth: Double, val eastNorth: Double)

/**
 * Closed outlines for drawing the uncertainty of a pose: circles, the error ellipse of a covariance and a heading
 * wedge. Pure, so it is testable without a map. Each ring repeats its first point at the end.
 */
object DebugGeometry {
    private const val CIRCLE_STEPS = 48
    private const val WEDGE_STEPS = 12

    /** Scale from standard deviations to the 95 % region of a 2-D normal distribution (chi-square, 2 d.o.f.). */
    val ELLIPSE_95_SCALE: Double = Confidence.radius95(1.0)

    fun circle(center: GeoPoint, radiusM: Double): List<GeoPoint> = ellipse(center, radiusM, radiusM, 0.0)

    /**
     * An ellipse with semi-axes [semiMajorM] and [semiMinorM], the major axis [angleRad] counter-clockwise from east.
     */
    fun ellipse(center: GeoPoint, semiMajorM: Double, semiMinorM: Double, angleRad: Double): List<GeoPoint> {
        val points = (0 until CIRCLE_STEPS).map { i ->
            val t = 2 * Math.PI * i / CIRCLE_STEPS
            val x = semiMajorM * cos(t)
            val y = semiMinorM * sin(t)
            offset(center, east = x * cos(angleRad) - y * sin(angleRad), north = x * sin(angleRad) + y * cos(angleRad))
        }
        return points + points.first()
    }

    /** The 95 % error ellipse of [covariance]. */
    fun errorEllipse(center: GeoPoint, covariance: PositionCovariance): List<GeoPoint> {
        val mean = (covariance.eastEast + covariance.northNorth) / 2
        val half = (covariance.eastEast - covariance.northNorth) / 2
        val spread = sqrt(half * half + covariance.eastNorth * covariance.eastNorth)
        val major = sqrt((mean + spread).coerceAtLeast(0.0)) * ELLIPSE_95_SCALE
        val minor = sqrt((mean - spread).coerceAtLeast(0.0)) * ELLIPSE_95_SCALE
        return ellipse(center, major, minor, 0.5 * atan2(2 * covariance.eastNorth, covariance.eastEast - covariance.northNorth))
    }

    /** A sector from [center] of [lengthM], [halfWidthDeg] either side of [headingDeg] (clockwise from north). */
    fun wedge(center: GeoPoint, headingDeg: Double, halfWidthDeg: Double, lengthM: Double): List<GeoPoint> {
        val arc = (0..WEDGE_STEPS).map { i ->
            val bearing = Math.toRadians(headingDeg - halfWidthDeg + 2 * halfWidthDeg * i / WEDGE_STEPS)
            offset(center, east = lengthM * sin(bearing), north = lengthM * cos(bearing))
        }
        return listOf(center) + arc + center
    }

    private fun offset(center: GeoPoint, east: Double, north: Double) = GeoPoint(
        center.latitude + north / METRES_PER_DEGREE,
        center.longitude + east / (METRES_PER_DEGREE * cos(Math.toRadians(center.latitude))),
    )
}
