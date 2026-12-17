package org.opentrafficmap.citstogo.intersection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun releasesTheArmOnceTheIntersectionIsLeftNotAtTheStopLine() {
        drive(position(150f, -1_500f, timeMs = 0L))

        assertEquals(setOf(1, 6), drive(position(150f, 400f, timeMs = 2_000L)).approach!!.laneIds)
        assertNull(drive(position(150f, 1_600f, timeMs = 3_000L)).approach)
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

    // Crossing 12 runs east-west (walked east from its first node at x = -800); crossing 13 runs north-south at x = -900,
    // so a user at the corner (-850, -1300) is nearer to 13 but faces 12 when walking east.
    private val corner = map.copy(
        lanes = map.lanes + lane(13, LaneType.Crosswalk, null, -900 to -1_200, -900 to -1_700),
    )
    private val cornerMaps = listOf(corner)
    private val walk = 1.2f

    @Test
    fun standingAtTheCornerWithoutAHeadingTakesTheNearerCrossing() {
        val fix = ApproachTracker().update(position(-850f, -1_300f, speed = null), cornerMaps, SremProfile.PEDESTRIAN)

        assertEquals(setOf(13), fix.approach!!.laneIds)
    }

    @Test
    fun facingEastPicksTheCrossingAheadNotTheNearerOne() {
        val fix = ApproachTracker().update(position(-850f, -1_300f, headingDeg = 90f, speed = walk), cornerMaps, SremProfile.PEDESTRIAN)

        assertEquals(setOf(12), fix.approach!!.laneIds)
    }

    @Test
    fun turningToFaceTheOtherCrossingSwitchesToIt() {
        val tracker = ApproachTracker()
        assertEquals(setOf(12), tracker.update(position(-850f, -1_300f, headingDeg = 90f, speed = walk), cornerMaps, SremProfile.PEDESTRIAN).approach!!.laneIds)

        val turned = tracker.update(position(-850f, -1_300f, headingDeg = 0f, speed = walk, timeMs = 1_000L), cornerMaps, SremProfile.PEDESTRIAN)

        assertEquals(setOf(13), turned.approach!!.laneIds)
    }

    @Test
    fun walkingPastTheFarEndReleasesTheCrossing() {
        val tracker = ApproachTracker()
        tracker.update(position(-700f, -1_300f, headingDeg = 90f, speed = walk), cornerMaps, SremProfile.PEDESTRIAN)

        val beyond = tracker.update(position(1_100f, -1_300f, headingDeg = 90f, speed = walk, timeMs = 10_000L), cornerMaps, SremProfile.PEDESTRIAN)

        assertNull(beyond.approach)
    }

    @Test
    fun withoutAHeadingTheCrossingIsReleasedOnceTheUserHasWalkedAcross() {
        val tracker = ApproachTracker()
        assertEquals(setOf(12), tracker.update(position(-700f, -1_300f, speed = null), cornerMaps, SremProfile.PEDESTRIAN).approach!!.laneIds)

        val beyond = tracker.update(position(1_100f, -1_300f, speed = null, timeMs = 10_000L), cornerMaps, SremProfile.PEDESTRIAN)

        assertNull(beyond.approach)
    }

    @Test
    fun turningRoundAndCrossingBackShowsItAgain() {
        val tracker = ApproachTracker()
        tracker.update(position(-700f, -1_300f, headingDeg = 90f, speed = walk), cornerMaps, SremProfile.PEDESTRIAN)
        tracker.update(position(1_100f, -1_300f, headingDeg = 90f, speed = walk, timeMs = 10_000L), cornerMaps, SremProfile.PEDESTRIAN)

        val back = tracker.update(position(1_100f, -1_300f, headingDeg = 270f, speed = walk, timeMs = 20_000L), cornerMaps, SremProfile.PEDESTRIAN)

        assertEquals(setOf(12), back.approach!!.laneIds)
    }

    @Test
    fun sidewalksDoNotWinOverCrossingsInTheSameMap() {
        val withSidewalk = corner.copy(lanes = corner.lanes + lane(15, LaneType.Sidewalk, null, -1_000 to -1_300, 1_000 to -1_300))

        assertEquals(
            setOf(setOf(12), setOf(13)),
            approaches(withSidewalk, SremProfile.PEDESTRIAN).map { it.laneIds }.toSet(),
        )
    }

    @Test
    fun aPressedArmIsMatchedInsteadOfTheNearerOne() {
        val tracker = ApproachTracker()
        assertEquals(setOf(13), tracker.update(position(-850f, -1_300f, speed = null), cornerMaps, SremProfile.PEDESTRIAN).approach!!.laneIds)

        tracker.choose(ManualChoice(DriverFixtures.key, 12))
        val pressed = tracker.update(position(-850f, -1_300f, speed = null, timeMs = 1_000L), cornerMaps, SremProfile.PEDESTRIAN)

        assertEquals(setOf(12), pressed.approach!!.laneIds)
        assertTrue(pressed.manual)
    }

    @Test
    fun pressingTheChosenArmAgainReturnsToAutomatic() {
        val tracker = ApproachTracker()
        tracker.choose(ManualChoice(DriverFixtures.key, 12))
        tracker.update(position(-850f, -1_300f, speed = null), cornerMaps, SremProfile.PEDESTRIAN)

        tracker.choose(null)
        val automatic = tracker.update(position(-850f, -1_300f, speed = null, timeMs = 1_000L), cornerMaps, SremProfile.PEDESTRIAN)

        assertEquals(setOf(13), automatic.approach!!.laneIds)
        assertFalse(automatic.manual)
    }

    @Test
    fun aPressedArmIsKeptThroughTheIntersectionUntilItsExitLane() {
        val tracker = ApproachTracker()
        tracker.choose(ManualChoice(DriverFixtures.key, 14))
        assertEquals(setOf(14), tracker.update(position(1_500f, 200f, timeMs = 0L), maps, car).approach!!.laneIds)

        // Past the stop line and inside the intersection: still the pressed arm.
        assertTrue(tracker.update(position(100f, 200f, timeMs = 1_000L), maps, car).manual)
        // Out along lane 4, which the arm leads into.
        assertFalse(tracker.update(position(-2_000f, 200f, timeMs = 2_000L), maps, car).manual)
    }

    @Test
    fun goingStraightThroughKeepsTheArmUntilItsExitLane() {
        val tracker = ApproachTracker()
        tracker.update(position(150f, -4_000f, timeMs = 0L), maps, car)
        assertEquals(setOf(1, 6), tracker.update(position(150f, -500f, timeMs = 1_000L), maps, car).approach!!.laneIds)

        // Inside, short of lane 3 (the exit of lane 1): the arm is kept.
        assertEquals(setOf(1, 6), tracker.update(position(150f, 1_000f, timeMs = 2_000L), maps, car).approach!!.laneIds)
        // 6 m along lane 3, which leads out of the intersection: released.
        assertNull(tracker.update(position(150f, 1_600f, timeMs = 3_000L), maps, car).approach)
    }

    @Test
    fun turningInsideTheIntersectionKeepsTheArmWhetherMovingOrStanding() {
        val tracker = ApproachTracker()
        tracker.update(position(150f, -4_000f, timeMs = 0L), maps, car)
        tracker.update(position(150f, -500f, timeMs = 1_000L), maps, car)

        val turning = tracker.update(position(200f, -300f, headingDeg = 90f, timeMs = 2_000L), maps, car)
        val standing = tracker.update(position(250f, -200f, headingDeg = 90f, speed = null, timeMs = 3_000L), maps, car)

        assertEquals(setOf(1, 6), turning.approach!!.laneIds)
        assertEquals(setOf(1, 6), standing.approach!!.laneIds)
    }

    @Test
    fun jitterBackBeforeTheStopLineResumesNormalMatching() {
        val tracker = ApproachTracker()
        tracker.update(position(150f, -4_000f, timeMs = 0L), maps, car)
        tracker.update(position(150f, -500f, timeMs = 1_000L), maps, car)

        val back = tracker.update(position(150f, -1_500f, timeMs = 2_000L), maps, car)

        assertEquals(setOf(1, 6), back.approach!!.laneIds)
    }

    @Test
    fun withoutAKnownExitTheOutlineOfTheIntersectionEndsTheCrossing() {
        val noConnections = maps.map { m -> m.copy(lanes = m.lanes.map { it.copy(connections = emptyList()) }) }
        val tracker = ApproachTracker()
        tracker.update(position(150f, -4_000f, timeMs = 0L), noConnections, car)
        assertEquals(setOf(1, 6), tracker.update(position(150f, -500f, timeMs = 1_000L), noConnections, car).approach!!.laneIds)
        assertEquals(setOf(1, 6), tracker.update(position(150f, 600f, timeMs = 2_000L), noConnections, car).approach!!.laneIds)

        // 16 m beyond the far side of the intersection's outline.
        assertNull(tracker.update(position(150f, 2_600f, timeMs = 3_000L), noConnections, car).approach)
    }

    @Test
    fun aPedestrianStaysOnACrossingWhileLookingAwayFromIt() {
        val tracker = ApproachTracker()
        assertEquals(setOf(12), tracker.update(position(0f, -1_200f, headingDeg = 90f, speed = walk), cornerMaps, SremProfile.PEDESTRIAN).approach!!.laneIds)

        val sideways = tracker.update(position(300f, -1_200f, headingDeg = 0f, speed = walk, timeMs = 1_000L), cornerMaps, SremProfile.PEDESTRIAN)

        assertEquals(setOf(12), sideways.approach!!.laneIds)
    }

    @Test
    fun aPressedArmAheadIsGivenUpOnceTheUserDrivesAwayFromIt() {
        val tracker = ApproachTracker()
        tracker.choose(ManualChoice(DriverFixtures.key, 14))
        assertTrue(tracker.update(position(3_000f, 200f, timeMs = 0L), maps, car).manual)
        assertTrue(tracker.update(position(6_000f, 200f, timeMs = 1_000L), maps, car).manual)
        // Standing drift does not count.
        assertTrue(tracker.update(position(9_000f, 200f, speed = null, timeMs = 2_000L), maps, car).manual)

        assertFalse(tracker.update(position(9_000f, 200f, timeMs = 3_000L), maps, car).manual)
    }

    @Test
    fun returningToAutomaticWithNothingPressedLeavesACrossingAlone() {
        val tracker = ApproachTracker()
        tracker.update(position(150f, -4_000f, timeMs = 0L), maps, car)
        tracker.update(position(150f, -500f, timeMs = 1_000L), maps, car)

        tracker.choose(null)
        val fix = tracker.update(position(150f, -300f, timeMs = 2_000L), maps, car)

        assertEquals(setOf(1, 6), fix.approach!!.laneIds)
    }

    @Test
    fun clearingAPressedArmInsideTheIntersectionKeepsTheDrivenCrossing() {
        val tracker = ApproachTracker()
        tracker.update(position(150f, -4_000f, timeMs = 0L), maps, car)
        tracker.choose(ManualChoice(DriverFixtures.key, 1))
        tracker.update(position(150f, -3_000f, timeMs = 1_000L), maps, car)
        tracker.update(position(150f, -500f, timeMs = 2_000L), maps, car)

        tracker.choose(null)
        val fix = tracker.update(position(150f, -300f, timeMs = 3_000L), maps, car)

        assertEquals(setOf(1, 6), fix.approach!!.laneIds)
        assertFalse(fix.manual)
    }

    @Test
    fun aLaneResolvesToItsArmOnlyWhereItIsAnIngressForTheProfile() {
        assertEquals(setOf(1, 6), armOfLane(map, car, 6)!!.laneIds)
        // Lane 3 leads out of the intersection, so it is nobody's arm.
        assertNull(armOfLane(map, car, 3))
        assertNull(armOfLane(map, SremProfile.PEDESTRIAN, 6))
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
