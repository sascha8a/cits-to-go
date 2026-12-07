package org.opentrafficmap.citstogo.ui.approval

import org.junit.Assert.assertEquals
import org.junit.Test
import org.opentrafficmap.citstogo.data.SessionCommand
import org.opentrafficmap.citstogo.intersection.IntersectionKey
import org.opentrafficmap.citstogo.intersection.IntersectionSnapshot
import org.opentrafficmap.citstogo.intersection.MapIntersection
import org.opentrafficmap.citstogo.intersection.SelectionSource
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.ui.DevicePosition

class SremRequestTest {
    private val now = 100_000L
    private val map = MapIntersection(
        key = IntersectionKey(7, 42), name = null, revision = 1, latitude = 0, longitude = 0,
        laneWidthCm = null, lanes = emptyList(), receivedAtMs = now,
    )
    private val snapshot = IntersectionSnapshot(map, null, SelectionSource.entries.first(), now)
    private val fix = DevicePosition(481_234_567, 162_345_678, 3f, null, 900, true, now - 1_000L)

    private fun build(
        approved: Boolean = true,
        intersection: IntersectionSnapshot = snapshot,
        position: DevicePosition? = fix,
    ) = SremRequest.build(approved, intersection, 3, 9, position, SremProfile.PASSENGER_CAR, now)

    @Test
    fun rejectsWithoutApprovalBeforeAnythingElse() {
        assertEquals(SremRequest.NotApproved, build(approved = false, intersection = snapshot.copy(map = null), position = null))
    }

    @Test
    fun rejectsWithoutMapGeometry() {
        assertEquals(SremRequest.NoMapGeometry, build(intersection = snapshot.copy(map = null)))
    }

    @Test
    fun rejectsMissingOrStalePosition() {
        assertEquals(SremRequest.StalePosition, build(position = null))
        assertEquals(SremRequest.StalePosition, build(position = fix.copy(timeMs = now - 5_001L)))
    }

    @Test
    fun buildsCommandFromIntersectionLanesPositionAndProfile() {
        val command = (build() as SremRequest.Ready).command
        assertEquals(
            SessionCommand.SendSrem(
                region = 7, intersectionId = 42, inboundLaneId = 3, outboundLaneId = 9,
                latitudeE7 = 481_234_567, longitudeE7 = 162_345_678, positionTimeMs = now - 1_000L,
                packageRequestTimeMs = command.packageRequestTimeMs, heading = 900, positionAccurate = true,
                profileCode = SremProfile.PASSENGER_CAR.preferenceCode,
            ),
            command,
        )
    }

    @Test
    fun aCoarsePositionIsNotMarkedAccurate() {
        // 4 m at 68 % is 6.5 m at 95 %.
        val command = (build(position = fix.copy(accuracyM = 4f)) as SremRequest.Ready).command

        assertEquals(false, command.positionAccurate)
    }
}
