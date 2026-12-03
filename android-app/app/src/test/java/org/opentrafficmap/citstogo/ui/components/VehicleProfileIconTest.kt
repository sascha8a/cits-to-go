package org.opentrafficmap.citstogo.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.cam.VehicleDimensions
import org.opentrafficmap.citstogo.srem.SremProfile

class VehicleProfileIconTest {
    @Test
    fun everyProfileHasTheIconOfItsOwnStationType() {
        assertEquals(
            mapOf(
                SremProfile.PEDESTRIAN to R.drawable.ic_station_type_pedestrian,
                SremProfile.BICYCLE to R.drawable.ic_station_type_cyclist,
                SremProfile.MOPED to R.drawable.ic_station_type_moped,
                SremProfile.MOTORCYCLE to R.drawable.ic_station_type_motorcycle,
                SremProfile.PASSENGER_CAR to R.drawable.ic_station_type_passenger_car,
                SremProfile.PUBLIC_TRANSPORT_BUS to R.drawable.ic_station_type_bus,
                SremProfile.LIGHT_TRUCK to R.drawable.ic_station_type_light_truck,
                SremProfile.HEAVY_TRUCK to R.drawable.ic_station_type_heavy_truck,
                SremProfile.SPECIAL_VEHICLE to R.drawable.ic_station_type_special_vehicles,
                SremProfile.TRAM to R.drawable.ic_station_type_tram,
            ),
            SremProfile.entries.associateWith { it.iconRes() },
        )
    }

    @Test
    fun profilesWithATrailerVariantShowItAndTheOthersKeepTheirIcon() {
        assertEquals(
            mapOf(
                SremProfile.PEDESTRIAN to R.drawable.ic_station_type_pedestrian,
                SremProfile.BICYCLE to R.drawable.ic_station_type_cyclist_trailer,
                SremProfile.MOPED to R.drawable.ic_station_type_moped,
                SremProfile.MOTORCYCLE to R.drawable.ic_station_type_motorcycle,
                SremProfile.PASSENGER_CAR to R.drawable.ic_station_type_passenger_car_trailer,
                SremProfile.PUBLIC_TRANSPORT_BUS to R.drawable.ic_station_type_bus,
                SremProfile.LIGHT_TRUCK to R.drawable.ic_station_type_light_truck_trailer,
                SremProfile.HEAVY_TRUCK to R.drawable.ic_station_type_heavy_truck_trailer,
                SremProfile.SPECIAL_VEHICLE to R.drawable.ic_station_type_special_vehicles,
                SremProfile.TRAM to R.drawable.ic_station_type_tram,
            ),
            SremProfile.entries.associateWith { it.iconRes(trailer = true) },
        )
        SremProfile.entries.forEach { assertEquals("$it", it.iconRes(), it.iconRes(trailer = false)) }
    }

    @Test
    fun exactlyTheProfilesWithATrailerSettingHaveATrailerIcon() {
        SremProfile.entries.forEach {
            assertEquals("$it", VehicleDimensions.hasTrailerSetting(it), it.iconRes(trailer = true) != it.iconRes())
        }
    }
}
