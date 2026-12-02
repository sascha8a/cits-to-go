package org.opentrafficmap.citstogo.livemap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.opentrafficmap.citstogo.station.DiscoveredStation

class MapPresentationTest {
    private val roadSideUnit = DiscoveredStation(
        macAddress = "02:00:00:00:00:01",
        firstSeenMs = 1_000,
        lastSeenMs = 1_000,
        latitudeE7 = 475_000_000,
        longitudeE7 = 140_000_000,
        geoNetworkingStationType = DiscoveredStation.ROAD_SIDE_UNIT_STATION_TYPE,
    )

    @Test
    fun aFocusedHistoryMarkerSuppliesACameraTargetWithoutADuplicatePin() {
        val history = MapPresentation.build(null, listOf(roadSideUnit), 5_000, true, 0, 2_000)
        val focus = requireNotNull(history.focus(roadSideUnit))
        assertEquals(47.5, focus.target.latitude, 0.00001)
        assertNull(focus.pin)
        assertNotNull(history.details(MarkerRef.Focus(roadSideUnit.macAddress), roadSideUnit))

        val hidden = MapPresentation.build(null, listOf(roadSideUnit), 5_000, false, 0, 2_000)
        assertEquals(focus.target, hidden.focus(roadSideUnit)?.pin)
        assertNull(hidden.focus(roadSideUnit.copy(latitudeE7 = null)))
    }

    @Test
    fun liveMarkerSelectionExpiresWithTheMarker() {
        val snapshot = LiveMapSnapshot(
            stations = listOf(LiveMapStation(1, 5, false, 0, 0, null, null, null, false, 1_000)),
            denms = emptyList(),
        )
        val fresh = MapPresentation.build(snapshot, emptyList(), 5_000, false, 0, 6_000)
        val expired = MapPresentation.build(snapshot, emptyList(), 5_000, false, 0, 6_001)
        assertNotNull(fresh.details(MarkerRef.Station(1), null))
        assertNull(expired.details(MarkerRef.Station(1), null))
    }
}
