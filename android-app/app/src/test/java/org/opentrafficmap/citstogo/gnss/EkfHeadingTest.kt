package org.opentrafficmap.citstogo.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** The heading of a walker with a phone that points somewhere else than where they go, and of a mounted phone. */
class EkfHeadingTest {
    /**
     * A walker at 1.3 m/s, or a vehicle at 5 m/s unless [speed] says otherwise. The phone points [offset] degrees
     * clockwise of the direction walked. [vibrationOffsetDeg] turns the step-like vibration away from the direction
     * of travel, as the vibration of a vehicle would be.
     */
    private class Walk(
        mounted: Boolean = false,
        viewing: Boolean = false,
        private val speed: Double = if (mounted) 5.0 else 1.3,
        private val vibrationOffsetDeg: Double = 0.0,
    ) {
        val filter = EkfFilter()
        var seconds = 0.0
        var direction = 90.0
        var offset = 38.0
        var tilt = 0.0
        private var east = 0.0
        private var north = 0.0

        init {
            filter.onContext(ContextSample(GaitFixtures.nanos(0.0), mounted, viewing))
        }

        fun go(duration: Double, yawRate: Double = 0.0, course: Boolean = false, fixes: Boolean = true) {
            val end = seconds + duration
            while (seconds < end - 1e-9) {
                direction += Math.toDegrees(yawRate) * 0.02
                east += speed * 0.02 * sin(Math.toRadians(direction))
                north += speed * 0.02 * cos(Math.toRadians(direction))
                seconds += 0.02
                val tick = Math.round(seconds * 50)
                filter.onImu(GaitFixtures.step(seconds, direction + vibrationOffsetDeg, yawRate.toFloat()))
                if (tick % 10 == 0L) {
                    val up = Math.toRadians(tilt)
                    filter.onHeading(
                        HeadingSample(
                            GaitFixtures.nanos(seconds), ((direction + offset + 360) % 360).toFloat(), 15f,
                            0f, cos(up).toFloat(), sin(up).toFloat(),
                        ),
                    )
                }
                if (fixes && tick % 50 == 0L) {
                    val sample = GnssFixtures.sample(seconds, east, north, speed.toFloat(), direction.toFloat().mod(360f).takeIf { course }, 8f)
                    filter.onFix(sample.copy(bearingAccuracyDeg = 8f.takeIf { course }), null)
                }
            }
        }

        fun error(): Double {
            val heading = filter.advance(GaitFixtures.nanos(seconds))!!.headingDeg!!
            return abs((heading - direction + 540) % 360 - 180)
        }

        fun sigma() = filter.advance(GaitFixtures.nanos(seconds))!!.headingSigmaDeg
    }

    @Test
    fun theStepsCorrectACoarseHeading() {
        val walk = Walk()
        walk.go(2.0, course = true)
        walk.go(30.0)
        assertTrue("error ${walk.error()}", walk.error() < 10.0)
        assertEquals(38.0, walk.filter.diagnostics.misalignmentDeg!!, 12.0)
        assertTrue(walk.filter.diagnostics.walking)
    }

    @Test
    fun theLineBetweenFixesStartsTheHeadingWithoutAReceiverCourse() {
        val walk = Walk()
        walk.go(60.0)
        assertTrue("error ${walk.error()}", walk.error() < 12.0)
    }

    @Test
    fun crossingTheStreetTurnsTheHeadingAtOnce() {
        val walk = Walk()
        walk.go(5.0, course = true)
        walk.go(25.0)
        val before = walk.filter.diagnostics.misalignmentDeg!!
        walk.go(2.0, yawRate = Math.PI / 4) // 90 degrees to the right
        walk.go(3.0)
        assertTrue("error ${walk.error()}", walk.error() < 15.0)
        assertEquals(before, walk.filter.diagnostics.misalignmentDeg!!, 8.0)
    }

    @Test
    fun takingThePhoneOutKeepsTheDirectionWalked() {
        val walk = Walk()
        walk.go(5.0, course = true)
        walk.go(25.0)
        walk.tilt = 60.0
        walk.offset = -20.0
        walk.go(6.0, fixes = false)
        assertEquals(1, walk.filter.diagnostics.poseChanges)
        assertTrue("error ${walk.error()}", walk.error() < 20.0)
        assertEquals(-20.0, walk.filter.diagnostics.misalignmentDeg!!, 20.0)
    }

    @Test
    fun lookingAtThePhoneGivesAHeadingStraightAway() {
        val walk = Walk(viewing = true)
        walk.offset = 5.0
        walk.tilt = 45.0
        walk.go(2.0)
        assertTrue("error ${walk.error()}", walk.error() < 10.0)
        assertTrue(walk.sigma()!! <= 30.0)
    }

    @Test
    fun aMountedPhoneLearnsItsAngleFromTheCourseAndHoldsItThroughATurn() {
        val walk = Walk(mounted = true)
        walk.go(20.0, course = true)
        walk.go(2.0, yawRate = Math.PI / 4, fixes = false)
        walk.go(5.0, fixes = false)
        assertTrue("error ${walk.error()}", walk.error() < 8.0)
        assertEquals(38.0, walk.filter.diagnostics.misalignmentDeg!!, 6.0)
    }

    @Test
    fun vibrationOfAVehicleIsNotTakenForSteps() {
        val walk = Walk(speed = 10.0, vibrationOffsetDeg = 60.0)
        walk.go(20.0, course = true)
        walk.go(20.0)
        assertTrue("error ${walk.error()}", walk.error() < 5.0)
        assertFalse(walk.filter.diagnostics.walking)
    }

    @Test
    fun aHeadingFromLongAgoIsNotCarriedOver() {
        val walk = Walk()
        walk.go(10.0, course = true)
        val later = GnssFixtures.sample(1_000.0, 0.0, 0.0, 1.3f, null, 8f)
        assertNull(walk.filter.onFix(later, null).estimate!!.headingDeg)
    }
}
