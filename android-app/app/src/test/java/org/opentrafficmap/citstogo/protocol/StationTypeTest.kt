package org.opentrafficmap.citstogo.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StationTypeTest {
    @Test
    fun selectableTypesMatchSupportedVehicleTypes() {
        assertEquals(
            StationType.entries.filterNot { it == StationType.TRAILER || it == StationType.ROAD_SIDE_UNIT },
            StationType.selectable,
        )
        assertTrue(StationType.PEDESTRIAN in StationType.selectable)
        assertTrue(StationType.CYCLIST in StationType.selectable)
        assertTrue(StationType.PASSENGER_CAR in StationType.selectable)
        assertFalse(StationType.TRAILER in StationType.selectable)
        assertFalse(StationType.ROAD_SIDE_UNIT in StationType.selectable)
    }

    @Test
    fun nonSelectableCodesFallBackToPedestrian() {
        assertEquals(StationType.CYCLIST, StationType.selectableFromCode(StationType.CYCLIST.code))
        assertEquals(StationType.PASSENGER_CAR, StationType.selectableFromCode(StationType.PASSENGER_CAR.code))
        assertEquals(StationType.PEDESTRIAN, StationType.selectableFromCode(StationType.TRAILER.code))
        assertEquals(StationType.PEDESTRIAN, StationType.selectableFromCode(255))
    }

    @Test
    fun cddStationTypesHaveNames() {
        val names = listOf(
            "Unknown",
            "Pedestrian",
            "Cyclist",
            "Moped",
            "Motorcycle",
            "Passenger car",
            "Bus",
            "Light truck",
            "Heavy truck",
            "Trailer",
            "Special vehicle",
            "Tram",
            "Light VRU vehicle",
            "Animal",
            "Agricultural vehicle",
            "Road-side unit",
        )

        assertEquals(names, (0..15).map { StationType.label(it) })
        assertEquals("Unknown (16)", StationType.label(16))
        assertEquals("Unknown (255)", StationType.label(255))
    }
}
