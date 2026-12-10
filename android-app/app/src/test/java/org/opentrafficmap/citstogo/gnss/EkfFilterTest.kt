package org.opentrafficmap.citstogo.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EkfFilterTest {
    private fun nanos(seconds: Double) = (seconds * 1e9).toLong() + 1_000_000_000L

    private fun drive(
        filter: PositionFilter,
        seconds: Int,
        speed: Float = 10f,
        bearing: Float = 0f,
        eastPerSecond: Double = 0.0,
        northPerSecond: Double = speed.toDouble(),
        accuracy: Float = 3f,
    ) {
        for (t in 0..seconds) {
            filter.onFix(
                GnssFixtures.sample(t.toDouble(), eastPerSecond * t, northPerSecond * t, speed, bearing, accuracy),
                null,
            )
        }
    }

    private fun imu(filter: PositionFilter, from: Double, to: Double, yawRate: Float) {
        var t = from
        while (t <= to + 1e-9) {
            filter.onImu(ImuSample(nanos(t), yawRate, null, null))
            t += 0.05
        }
    }

    @Test
    fun followsAStraightDriveWithSpeedAndHeading() {
        val filter = EkfFilter()
        drive(filter, 20)
        val estimate = filter.estimate!!
        assertEquals(200.0, GnssFixtures.northOf(estimate), 2.0)
        assertEquals(0.0, GnssFixtures.eastOf(estimate), 2.0)
        assertEquals(10.0, estimate.speedMps!!, 0.5)
        assertEquals(0.0, estimate.headingDeg!!.let { if (it > 180) it - 360 else it }, 3.0)
    }

    @Test
    fun theGyroscopeCarriesTheHeadingThroughAFixOutage() {
        val with = EkfFilter()
        val without = EkfFilter().also { it.configure(FilterOptions(useGyro = false)) }
        for (filter in listOf(with, without)) {
            drive(filter, 10)
            imu(filter, 0.0, 10.0, 0f)
            imu(filter, 10.05, 13.0, 0.2f) // 0.2 rad/s clockwise for three seconds
        }
        val turned = with.advance(nanos(13.0))!!
        val straight = without.advance(nanos(13.0))!!
        assertEquals(34.4, turned.headingDeg!!, 5.0)
        assertTrue("east ${GnssFixtures.eastOf(turned)}", GnssFixtures.eastOf(turned) > 5.0)
        assertEquals(0.0, straight.headingDeg!!.let { if (it > 180) it - 360 else it }, 5.0)
        assertEquals(0.0, GnssFixtures.eastOf(straight), 1.0)
    }

    @Test
    fun aSingleJumpIsRejectedAndALastingOneAccepted() {
        val filter = EkfFilter()
        drive(filter, 15)
        val before = filter.estimate!!

        val jump = filter.onFix(GnssFixtures.sample(16.0, 500.0, 160.0, 10f, 0f, 3f), null)
        assertNull(jump.estimate)
        assertEquals(before, filter.estimate)
        assertTrue(jump.nis!! > OutlierGate.CHI2_2D_999)

        filter.onFix(GnssFixtures.sample(17.0, 500.0, 170.0, 10f, 0f, 3f), null)
        val third = filter.onFix(GnssFixtures.sample(18.0, 500.0, 180.0, 10f, 0f, 3f), null)
        assertEquals(500.0, GnssFixtures.eastOf(third.estimate!!), 5.0)
    }

    @Test
    fun theGateCanBeSwitchedOff() {
        val filter = EkfFilter().also { it.configure(FilterOptions(gateEnabled = false)) }
        drive(filter, 15)
        val jump = filter.onFix(GnssFixtures.sample(16.0, 500.0, 160.0, 10f, 0f, 3f), null)
        assertNotNull(jump.estimate)
    }

    @Test
    fun learnsTheOffsetBetweenCompassAndTravelDirection() {
        val filter = EkfFilter()
        for (t in 0..60) {
            filter.onFix(GnssFixtures.sample(t.toDouble(), 10.0 * t, 0.0, 10f, 90f, 3f), null)
            for (k in 0 until 5) {
                val at = t + k * 0.2
                filter.onHeading(HeadingSample(nanos(at), 130f, 8f)) // phone points 40 degrees right of the car
            }
        }
        assertEquals(40.0, filter.diagnostics.misalignmentDeg!!, 2.0)
    }

    @Test
    fun theCompassIsNotTrustedBeforeTheOffsetIsKnown() {
        val filter = EkfFilter()
        drive(filter, 3, bearing = 0f)
        val before = filter.estimate!!.headingDeg!!
        filter.onHeading(HeadingSample(nanos(3.5), 170f, 5f))
        assertEquals(before, filter.advance(nanos(3.5))!!.headingDeg!!, 0.5)
    }

    @Test
    fun holdsTheHeadingWhileStanding() {
        val filter = EkfFilter()
        drive(filter, 10, speed = 10f, bearing = 90f, eastPerSecond = 10.0, northPerSecond = 0.0)
        val east = 100.0
        for (t in 11..40) filter.onFix(GnssFixtures.sample(t.toDouble(), east, 0.0, 0f, null, 3f), null)
        val estimate = filter.estimate!!
        assertEquals(90.0, estimate.headingDeg!!, 5.0)
        assertEquals(0.0, estimate.speedMps!!, 0.5)
    }

    @Test
    fun anEarlierFixIsIgnored() {
        val filter = EkfFilter()
        drive(filter, 5)
        assertNull(filter.onFix(GnssFixtures.sample(3.0, 0.0, 30.0, 10f, 0f, 3f), null).estimate)
    }

    @Test
    fun exposesThePositionCovarianceAndItGrowsWithoutFixes() {
        val filter = EkfFilter()
        assertNull(filter.diagnostics.positionCovariance)
        drive(filter, 10)
        imu(filter, 0.0, 10.0, 0f)
        val fresh = filter.diagnostics.positionCovariance!!
        assertTrue(fresh.eastEast > 0 && fresh.northNorth > 0)
        imu(filter, 10.05, 14.0, 0f)
        filter.advance(nanos(14.0))
        val later = filter.diagnostics.positionCovariance!!
        assertTrue("${fresh.northNorth} -> ${later.northNorth}", later.northNorth > fresh.northNorth)
    }
}
