package org.opentrafficmap.citstogo.intersection

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentrafficmap.citstogo.ui.DevicePosition
import org.opentrafficmap.citstogo.ui.intersection.IntersectionGeometry
import org.opentrafficmap.citstogo.ui.SremRequestUiState
import org.opentrafficmap.citstogo.data.SremPhase
import org.opentrafficmap.citstogo.data.SremState
import org.opentrafficmap.citstogo.ui.intersection.intersectionRequestPresentation
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.ui.IntersectionScreenStatus
import org.opentrafficmap.citstogo.ui.intersection.validIntersectionSelection

class IntersectionPresentationTest {
    private val map = MapIntersection(
        key = IntersectionKey(3, 10), name = null, revision = 1, latitude = 0, longitude = 0,
        laneWidthCm = null, receivedAtMs = 1_000,
        lanes = listOf(
            // The first drawn connector follows the outbound-to-inbound MAPEM declaration.
            MapLane(2, null, null, LaneType.Crosswalk, false, true,
                listOf(LaneNode(3_000, 1_000), LaneNode(4_000, 1_000)), listOf(LaneConnection(1, 7, null, null))),
            MapLane(1, null, null, LaneType.Crosswalk, true, false,
                listOf(LaneNode(0, 0), LaneNode(1_000, 0)), listOf(LaneConnection(2, 7, null, null))),
        ),
    )
    private val snapshot = IntersectionSnapshot(map, null, SelectionSource.LatestObserved, 1_000)
    private val position = DevicePosition(0, 0, 1f, 1f, 0, false, 1_000)
    private val status = IntersectionScreenStatus(active = true, connected = true, srem = SremState())
    private val pair = listOf(1, 2)

    @Test
    fun tappingTheDrawnConnectorAtZoomAndPanUsesTheCanonicalMovement() {
        val geometry = IntersectionGeometry(map)
        val projection = requireNotNull(geometry.project(400f, 280f, 2f, Offset(-120f, -70f), 28f))
        val connector = geometry.connectors.single()
        assertEquals(2, connector.lane.id)
        val points = connector.project(projection, 192f).polyline()
        val middle = points[points.size / 2]
        assertEquals(pair, geometry.selectAt(
            SremProfile.PEDESTRIAN, listOf(1), projection, Offset(middle.x, middle.y),
            laneSlopPx = 0f, connectionSlopPx = 1f, controlDistancePx = 192f,
        ))
    }

    @Test
    fun savedSelectionUsesTheSameLaneCompatibilityAndDirectionAsNewTaps() {
        val oneWay = map.copy(lanes = listOf(map.lanes.first().copy(connections = emptyList()), map.lanes.last()))
        assertEquals(pair, validIntersectionSelection(oneWay, SremProfile.PEDESTRIAN, listOf(2, 1)))
        assertEquals(listOf(2, 1), validIntersectionSelection(map, SremProfile.PEDESTRIAN, listOf(2, 1)))
        assertTrue(validIntersectionSelection(map, SremProfile.BICYCLE, pair).isEmpty())
        val withoutConnection = map.copy(lanes = map.lanes.map { it.copy(connections = emptyList()) })
        assertTrue(validIntersectionSelection(withoutConnection, SremProfile.PEDESTRIAN, pair).isEmpty())
    }

    @Test
    fun requestReadinessChangesWhenTheFixAgesWithoutANewPosition() {
        assertTrue(intersectionRequestPresentation(status, snapshot, pair, true, position, 6_000).canSubmit)
        assertFalse(intersectionRequestPresentation(status, snapshot, pair, true, position, 6_001).canSubmit)
        assertFalse(intersectionRequestPresentation(status, snapshot, pair, false, position, 6_000).canSubmit)
        val disconnected = status.copy(connected = false)
        assertFalse(intersectionRequestPresentation(disconnected, snapshot, pair, true, position, 6_000).canSubmit)
    }

    @Test
    fun requestDetailsAndPhaseOnlyApplyToTheMatchingMovement() {
        val request = SremState(
            phase = SremPhase.Processing, summary = "Controller processing", requestId = 99,
            region = 3, intersectionId = 10, inboundLaneId = 1, outboundLaneId = 2,
        )
        val matching = intersectionRequestPresentation(status.copy(srem = request), snapshot, pair, true, position, 1_000)
        assertEquals(SremRequestUiState.Processing, matching.state)
        assertTrue(matching.detail.contains("request 99"))
        val unrelated = intersectionRequestPresentation(
            status.copy(srem = request.copy(region = 4)), snapshot, pair, true, position, 1_000,
        )
        assertEquals(SremRequestUiState.Ready, unrelated.state)
        assertFalse(unrelated.detail.contains("request 99"))
    }
}
