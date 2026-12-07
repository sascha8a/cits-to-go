package org.opentrafficmap.citstogo.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentrafficmap.citstogo.gnss.GnssFixtures.eastOf
import org.opentrafficmap.citstogo.gnss.GnssFixtures.northOf
import org.opentrafficmap.citstogo.gnss.GnssFixtures.sample
import kotlin.math.abs

class GnssEstimatorTest {
    private val estimator = GnssEstimator()

    /** Northwards at 10 m/s, one fix a second. */
    private fun drive(seconds: Int, jitterM: Double = 0.0) = (0 until seconds).map {
        val east = if (it % 2 == 0) jitterM else -jitterM
        estimator.add(sample(it.toDouble(), eastM = east, northM = it * 10.0, speed = 10f, bearing = 0f))!!
    }

    @Test
    fun smoothsJitterAndFollowsTheDrive() {
        val last = drive(20, jitterM = 4.0).last()

        assertTrue("east ${eastOf(last)}", abs(eastOf(last)) < 3.0)
        assertEquals(190.0, northOf(last), 3.0)
        assertEquals(10.0, last.speedMps!!, 0.5)
        assertTrue(minOf(last.headingDeg!!, 360 - last.headingDeg!!) < 5.0)
    }

    @Test
    fun dropsASingleJumpButAcceptsALastingOne() {
        drive(5)

        assertNull(estimator.add(sample(5.0, eastM = 300.0, northM = 50.0, speed = 10f, bearing = 0f)))
        assertEquals(0.0, eastOf(estimator.estimate!!), 1.0)
        assertNull(estimator.add(sample(6.0, eastM = 300.0, northM = 60.0, speed = 10f, bearing = 0f)))
        val accepted = estimator.add(sample(7.0, eastM = 300.0, northM = 70.0, speed = 10f, bearing = 0f))

        assertEquals(300.0, eastOf(accepted!!), 1.0)
    }

    @Test
    fun aJumpDoesNotDisturbTheFixesAfterIt() {
        drive(5)
        estimator.add(sample(5.0, eastM = 300.0, northM = 50.0, speed = 10f, bearing = 0f))

        val next = estimator.add(sample(6.0, northM = 60.0, speed = 10f, bearing = 0f))!!

        assertEquals(0.0, eastOf(next), 1.0)
        assertEquals(60.0, northOf(next), 2.0)
    }

    @Test
    fun standingHoldsTheHeadingWithGrowingUncertaintyAndBarelyDrifts() {
        val moving = drive(5).last()

        val standing = (5..30).map {
            estimator.add(sample(it.toDouble(), eastM = if (it % 2 == 0) 4.0 else -4.0, northM = 45.0, speed = 0f))!!
        }.last()

        assertTrue(abs(eastOf(standing)) < 3.0)
        val turned = (standing.headingDeg!! - moving.headingDeg!!).mod(360.0)
        assertTrue("turned $turned", minOf(turned, 360 - turned) < 15.0)
        assertTrue(standing.headingSigmaDeg!! > moving.headingSigmaDeg!!)
    }

    @Test
    fun predictsAlongTheHeadingForAtMostThreeSeconds() {
        val last = drive(10).last()

        val soon = last.predictAt(last.elapsedNanos + 1_000_000_000L)
        val late = last.predictAt(last.elapsedNanos + 20_000_000_000L)

        assertEquals(100.0, northOf(soon), 2.0)
        assertEquals(120.0, northOf(late), 3.0)
        assertTrue(soon.horizontalSigmaM > last.horizontalSigmaM)
        assertTrue(late.horizontalSigmaM > soon.horizontalSigmaM)
        assertEquals(last.utcMs + 1_000, soon.utcMs)
        assertEquals(20_000L, late.ageMs(late.elapsedNanos))
    }

    @Test
    fun neverClaimsToBeBetterThanTheReceiver() {
        val last = drive(30).last()

        assertTrue(last.horizontal68M >= 5.0 - 1e-6)
    }

    @Test
    fun anOverConfidentReceiverGetsAWiderUncertainty() {
        val honest = (0..30).map { estimator.add(sample(it.toDouble(), speed = 0f))!! }.last()
        estimator.reset()

        var scattered: GnssEstimate? = null
        for (second in 0..30) {
            val east = if (second % 2 == 0) 9.0 else -9.0
            scattered = estimator.add(sample(second.toDouble(), eastM = east, accuracy = 5f)) ?: scattered
        }

        assertTrue(scattered!!.horizontalSigmaM > 1.3 * honest.horizontalSigmaM)
    }

    @Test
    fun weakSignalWidensTheUncertainty() {
        val weak = SatelliteSummary(visible = 20, used = 4, strongestCn0DbHz = 22f, dualFrequency = false)

        val estimate = estimator.add(sample(0.0), weak)!!

        assertEquals(1.5 * Confidence.sigmaFromRadius68(5.0), estimate.horizontalSigmaM, 1e-6)
    }

    @Test
    fun networkFixesOnlyFillInWhenThePreciseProviderIsSilent() {
        estimator.add(sample(0.0))
        val coarse = { seconds: Double -> sample(seconds, eastM = 80.0, accuracy = 60f, provider = GnssProvider.Network) }

        assertNull(estimator.add(coarse(2.0)))
        assertNotNull(estimator.add(coarse(8.0)))
        // Satellites then replace the network guess outright.
        assertEquals(0.0, eastOf(estimator.add(sample(9.0))!!), 0.1)
    }

    @Test
    fun ignoresFixesFromThePast() {
        estimator.add(sample(5.0))

        assertNull(estimator.add(sample(4.0, eastM = 10.0)))
    }

    @Test
    fun missingValuesStayMissing() {
        val estimate = estimator.add(sample(0.0, accuracy = null))!!

        assertEquals(10.0, estimate.horizontal68M, 1e-6)
        assertNull(estimate.speedMps)
        assertNull(estimate.headingDeg)
        assertNull(estimate.verticalSigmaM)
    }

    @Test
    fun rawModePassesFixesThroughAndSwitchingResetsTheFilter() {
        drive(5)
        estimator.smoothing = false
        assertNull(estimator.estimate)

        estimator.add(sample(5.0, speed = 10f, bearing = 90f))
        val jumped = estimator.add(sample(6.0, eastM = 300.0, speed = 10f, bearing = 90f))!!
        val standing = estimator.add(sample(7.0, eastM = 301.0, speed = 0f, bearing = 12f))!!

        assertEquals(300.0, eastOf(jumped), 0.01)
        assertEquals(Confidence.sigmaFromRadius68(5.0), jumped.horizontalSigmaM, 1e-6)
        assertEquals(90.0, standing.headingDeg!!, 0.0)
        assertEquals(standing, standing.predictAt(standing.elapsedNanos + 2_000_000_000L))
    }

    @Test
    fun mockFixesAreMarkedAndDoNotMixWithRealOnes() {
        drive(3)

        val mock = estimator.add(sample(3.0, eastM = 5_000.0, mock = true))!!

        assertTrue(mock.mock)
        assertEquals(5_000.0, eastOf(mock), 1.0)
    }

    @Test
    fun aLogLineReplaysAsTheSameSample() {
        val recorded = sample(1.0, eastM = 12.0, speed = 3.5f, bearing = 10f, mock = true)

        assertEquals(recorded, GnssSample.parse("12:00:00 FINE Gnss: ${recorded.toLogLine()} smoothing=true"))
        assertNull(GnssSample.parse("USB inventory: count=1"))
    }
}
