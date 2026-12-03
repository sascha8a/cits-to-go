package org.opentrafficmap.citstogo.livemap

import org.junit.Assert.assertEquals
import org.junit.Test

class StationIconGroupTest {
    @Test
    fun iconGroupsFollowTheStationType() {
        val groups = mapOf(
            1 to StationIconGroup.VulnerableRoadUser,
            2 to StationIconGroup.VulnerableRoadUser,
            3 to StationIconGroup.VulnerableRoadUser,
            4 to StationIconGroup.VulnerableRoadUser,
            5 to StationIconGroup.Car,
            6 to StationIconGroup.TruckOrBus,
            7 to StationIconGroup.TruckOrBus,
            8 to StationIconGroup.TruckOrBus,
            9 to StationIconGroup.TruckOrBus,
            10 to StationIconGroup.SpecialVehicle,
            11 to StationIconGroup.Tram,
            12 to StationIconGroup.VulnerableRoadUser,
            13 to StationIconGroup.VulnerableRoadUser,
            14 to StationIconGroup.SpecialVehicle,
            15 to StationIconGroup.RoadSideUnit,
        )

        for (stationType in 0..255) {
            val expected = groups[stationType] ?: StationIconGroup.Unknown
            assertEquals("$stationType", expected, StationIconGroup.forStationType(stationType))
        }
        val icons = StationIconGroup.entries.map { it.icon }
        assertEquals(icons.size, icons.toSet().size)
    }
}
