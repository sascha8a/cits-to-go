package org.opentrafficmap.citstogo.gnss

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot

class DebugGeometryTest {
    private val center = GeoPoint(48.2, 16.37)

    private fun east(p: GeoPoint) = (p.longitude - center.longitude) * METRES_PER_DEGREE * cos(Math.toRadians(center.latitude))
    private fun north(p: GeoPoint) = (p.latitude - center.latitude) * METRES_PER_DEGREE

    @Test
    fun aCircleIsClosedAndEveryPointIsAtTheRadius() {
        val ring = DebugGeometry.circle(center, 20.0)
        assertEquals(ring.first(), ring.last())
        ring.forEach { assertEquals(20.0, hypot(east(it), north(it)), 0.05) }
    }

    @Test
    fun theErrorEllipseOfAnIsotropicCovarianceIsTheNinetyFivePercentCircle() {
        val ring = DebugGeometry.errorEllipse(center, PositionCovariance(4.0, 4.0, 0.0))
        ring.forEach { assertEquals(Confidence.radius95(2.0), hypot(east(it), north(it)), 0.05) }
    }

    @Test
    fun theErrorEllipseIsElongatedAlongTheLargeVariance() {
        val ring = DebugGeometry.errorEllipse(center, PositionCovariance(eastEast = 1.0, northNorth = 25.0, eastNorth = 0.0))
        assertEquals(5.0 * DebugGeometry.ELLIPSE_95_SCALE, ring.maxOf { north(it) }, 0.05)
        assertEquals(1.0 * DebugGeometry.ELLIPSE_95_SCALE, ring.maxOf { east(it) }, 0.05)
    }

    @Test
    fun aCorrelatedCovarianceTurnsTheEllipseTowardsNorthEast() {
        // Equal variances with positive correlation: the major axis points north-east.
        val ring = DebugGeometry.errorEllipse(center, PositionCovariance(10.0, 10.0, 8.0))
        val farthest = ring.maxByOrNull { hypot(east(it), north(it)) }!!
        assertEquals(east(farthest), north(farthest), 0.2)
        assertEquals(Math.sqrt(18.0) * DebugGeometry.ELLIPSE_95_SCALE, hypot(east(farthest), north(farthest)), 0.05)
    }

    @Test
    fun aWedgeStartsAtTheCenterAndSpansTheHeading() {
        val ring = DebugGeometry.wedge(center, headingDeg = 90.0, halfWidthDeg = 10.0, lengthM = 30.0)
        assertEquals(center, ring.first())
        assertEquals(center, ring.last())
        val tips = ring.drop(1).dropLast(1)
        tips.forEach { assertEquals(30.0, hypot(east(it), north(it)), 0.05) }
        // Heading east: the middle of the arc is due east, the ends are 10 degrees either side.
        val middle = tips[tips.size / 2]
        assertEquals(30.0, east(middle), 0.05)
        assertEquals(0.0, north(middle), 0.05)
        assertEquals(30.0 * Math.sin(Math.toRadians(10.0)), kotlin.math.abs(north(tips.first())), 0.05)
    }
}
