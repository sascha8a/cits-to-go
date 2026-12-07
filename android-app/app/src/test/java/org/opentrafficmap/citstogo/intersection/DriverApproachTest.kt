package org.opentrafficmap.citstogo.intersection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentrafficmap.citstogo.intersection.DriverFixtures.lane
import org.opentrafficmap.citstogo.intersection.DriverFixtures.map
import org.opentrafficmap.citstogo.intersection.DriverFixtures.position
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.ui.DevicePosition

class DriverApproachTest {
    private val maps = listOf(map)
    private val car = SremProfile.PASSENGER_CAR
    private val tracker = ApproachTracker()

    private fun drive(position: DevicePosition) = tracker.update(position, maps, car)

    @Test
    fun matchesTheArmNotASingleLane() {
        val approach = drive(position(150f, -4_000f)).approach!!

        assertEquals(setOf(1, 6), approach.laneIds)
        assertEquals(30.0, approach.distanceToStopLineM, 0.5)
    }

    @Test
    fun rejectsTravelAgainstTheArmAndPositionsPastTheStopLine() {
        assertNull(drive(position(150f, -4_000f, headingDeg = 180f)).approach)
        assertNull(ApproachTracker().update(position(150f, 300f), maps, car).approach)
    }

    @Test
    fun noisyTrackKeepsTheArmAndTheDistanceNeverGrows() {
        val noise = listOf(0f to 0f, 600f to 500f, -500f to -700f, 700f to 900f, -600f to -800f, 400f to 600f)
        var distance = Double.MAX_VALUE
        noise.forEachIndexed { second, (dx, dy) ->
            val fix = drive(position(150f + dx, -6_000f + second * 800f + dy, timeMs = second * 1_000L))

            val approach = fix.approach!!
            assertEquals(setOf(1, 6), approach.laneIds)
            assertTrue("$second: ${approach.distanceToStopLineM} > $distance", approach.distanceToStopLineM <= distance)
            distance = approach.distanceToStopLineM
        }
    }

    @Test
    fun drawsThePositionOnTheRoadWithTheRoadsHeading() {
        val fix = drive(position(700f, -4_000f, headingDeg = 20f))

        val drawn = map.positionInIntersectionCm(fix.position.latitudeE7, fix.position.longitudeE7)
        // The middle lane of the two is lane 6 at x = 0.
        assertEquals(0.0, drawn.x.toDouble(), 10.0)
        assertEquals(0f, fix.position.headingDeg!!, 0.1f)
    }

    @Test
    fun standingKeepsMatchDistanceAndHeadingWhileTheFixDrifts() {
        val moving = drive(position(150f, -2_000f, timeMs = 0L))

        val standing = drive(position(900f, -1_200f, speed = null, timeMs = 1_000L))

        assertEquals(moving.approach, standing.approach)
        assertEquals(0f, standing.position.headingDeg!!, 0.1f)
    }

    @Test
    fun theSameFixIsNotCountedTwice() {
        val fix = position(150f, -4_000f)
        val first = drive(fix)

        assertSame(first, drive(fix))
    }

    @Test
    fun releasesTheArmOnceDrivenPastTheStopLine() {
        drive(position(150f, -1_500f, timeMs = 0L))

        assertNull(drive(position(150f, 400f, timeMs = 2_000L)).approach)
    }

    @Test
    fun cyclistUsesTheBikeLaneAndFallsBackToCarLanes() {
        val byArm = approaches(map, SremProfile.BICYCLE).map { it.laneIds }.toSet()

        assertEquals(setOf(setOf(10), setOf(2), setOf(14)), byArm)
        assertEquals(setOf(10, 2, 14, 3, 4), visibleLaneIds(map, SremProfile.BICYCLE))
    }

    @Test
    fun eachProfileOnlySeesItsOwnLanes() {
        assertEquals(setOf(1, 6, 2, 3, 4, 5, 14), visibleLaneIds(map, car))
        assertEquals(setOf(11), visibleLaneIds(map, SremProfile.TRAM))
        assertEquals(setOf(12), visibleLaneIds(map, SremProfile.PEDESTRIAN))
    }

    @Test
    fun pedestrianMatchesTheCrosswalkWithoutAHeading() {
        val fix = tracker.update(position(0f, -1_300f, speed = null), maps, SremProfile.PEDESTRIAN)

        assertEquals(setOf(12), fix.approach!!.laneIds)
    }

    @Test
    fun lanesWithoutAnApproachIdAreGroupedByDirectionAndProximity() {
        val unnumbered = map.copy(
            lanes = listOf(
                lane(1, LaneType.Vehicle, null, 300 to -1_000, 300 to -8_000),
                lane(6, LaneType.Vehicle, null, 0 to -1_000, 0 to -8_000),
                lane(14, LaneType.Vehicle, null, 1_000 to 200, 8_000 to 200),
            ),
        )

        assertEquals(setOf(setOf(1, 6), setOf(14)), approaches(unnumbered, car).map { it.laneIds }.toSet())
    }
}
