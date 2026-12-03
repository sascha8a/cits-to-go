package org.opentrafficmap.citstogo.srem

import org.junit.Assert.assertEquals
import org.junit.Test
import org.opentrafficmap.citstogo.ui.DevicePosition
import org.opentrafficmap.citstogo.intersection.IntersectionKey
import org.opentrafficmap.citstogo.intersection.LaneNode
import org.opentrafficmap.citstogo.intersection.LaneType
import org.opentrafficmap.citstogo.intersection.MapIntersection
import org.opentrafficmap.citstogo.intersection.MapLane

class SremEtaTest {
    @Test
    fun nearbyLaneUsesCurrentTime() {
        assertEquals(1_000L, estimateSremRequestTimeMs(1_000L, 49.9, null, SremProfile.PEDESTRIAN))
    }

    @Test
    fun reliableSpeedCalculatesArrivalTime() {
        assertEquals(11_000L, estimateSremRequestTimeMs(1_000L, 100.0, 10f, SremProfile.PASSENGER_CAR))
    }

    @Test
    fun unavailableSpeedUsesProfileFallbackAndBoundsLeadTime() {
        assertEquals(61_000L, estimateSremRequestTimeMs(1_000L, 10_000.0, null, SremProfile.PEDESTRIAN))
    }

    @Test
    fun requestUsesShortestDistanceToSelectedLaneAndFallsBackToIntersectionCenter() {
        val lane = MapLane(
            id = 4, ingressApproach = null, egressApproach = null, laneType = LaneType.Vehicle,
            ingress = true, egress = false, nodes = listOf(LaneNode(-5_000, 10_000), LaneNode(5_000, 10_000)),
            connections = emptyList(),
        )
        val map = MapIntersection(
            key = IntersectionKey(null, 1), name = null, revision = 1, latitude = 0, longitude = 0,
            laneWidthCm = null, lanes = listOf(lane), receivedAtMs = 1_000L,
        )
        val position = DevicePosition(0, 0, 2f, 10f, 0, false, 1_000L)
        assertEquals(11_000L, sremPackageRequestTimeMs(map, lane.id, position, SremProfile.PASSENGER_CAR, 1_000L))
        assertEquals(1_000L, sremPackageRequestTimeMs(map, -1, position, SremProfile.PASSENGER_CAR, 1_000L))
    }
}
