package org.opentrafficmap.citstogo.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class HeadingHelpersTest {
    private fun axes(detector: WalkingAxis, samples: List<ImuSample>) = samples.mapNotNull(detector::add)

    @Test
    fun theStepsGiveTheLineWalkedAlong() {
        val detector = WalkingAxis()
        val found = axes(detector, GaitFixtures.walk(0.0, 10.0, directionDeg = 37.0))
        assertTrue(found.isNotEmpty())
        found.forEach { assertEquals(37.0, it.axisDeg, 3.0) }
        assertTrue(detector.walking)
        assertEquals(1.8, detector.stepRateHz, 0.5)
    }

    @Test
    fun theStepsAreFoundWithoutAVerticalComponent() {
        val old = GaitFixtures.walk(0.0, 10.0, directionDeg = 120.0).map { it.copy(upAccelMps2 = null) }
        val found = axes(WalkingAxis(), old)
        assertTrue(found.isNotEmpty())
        found.forEach { assertEquals(120.0, it.axisDeg, 5.0) }
    }

    @Test
    fun standingStillAndEngineVibrationAreNotWalking() {
        val still = (0 until 500).map { ImuSample(GaitFixtures.nanos(it * 0.02), 0f, 0.05f * (it % 3), 0.02f, 0.03f) }
        assertTrue(axes(WalkingAxis(), still).isEmpty())
        val vibration = (0 until 500).map {
            val a = (0.8 * sin(2 * Math.PI * 17 * it * 0.02)).toFloat()
            ImuSample(GaitFixtures.nanos(it * 0.02), 0f, a, a, a)
        }
        val detector = WalkingAxis()
        assertTrue(axes(detector, vibration).isEmpty())
        assertFalse(detector.walking)
    }

    @Test
    fun aWindowWithATurnGivesNothing() {
        val turning = GaitFixtures.walk(0.0, 4.0, directionDeg = 0.0).map { it.copy(yawRateRadS = 0.8f) }
        assertTrue(axes(WalkingAxis(), turning).isEmpty())
    }

    @Test
    fun aReorientationIsReportedOnceAndSwayNotAtAll() {
        val tracker = PoseTracker()
        var changes = 0
        fun feed(from: Int, to: Int, tiltDeg: (Int) -> Double) {
            for (i in from until to) {
                val tilt = Math.toRadians(tiltDeg(i))
                if (tracker.add(GaitFixtures.nanos(i * 0.2), 0.0, cos(tilt), sin(tilt)) != null) changes++
            }
        }
        feed(0, 100) { 20.0 * sin(2 * Math.PI * 0.9 * it * 0.2) }
        assertEquals(0, changes)
        feed(100, 160) { 70.0 }
        assertEquals(1, changes)
    }

    @Test
    fun theLineBetweenFixesGivesACourseOnceItIsLongEnough() {
        val course = DisplacementCourse()
        val first = GnssFixtures.sample(0.0, 0.0, 0.0)
        assertNull(course.add(first.latitude, first.longitude, 5.0, first.elapsedNanos))
        val near = GnssFixtures.sample(10.0, 10.0, 0.0)
        assertNull(course.add(near.latitude, near.longitude, 5.0, near.elapsedNanos))
        val far = GnssFixtures.sample(40.0, 40.0, 0.0)
        val result = course.add(far.latitude, far.longitude, 5.0, far.elapsedNanos)
        assertNotNull(result)
        assertEquals(90.0, result!!.courseDeg, 1.0)
    }
}
