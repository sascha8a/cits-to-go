package org.opentrafficmap.citstogo.livemap

/** The station icons of the map: a circle in the colour of the group with its pictogram. */
enum class StationIconGroup {
    Car,
    TruckOrBus,
    Tram,
    VulnerableRoadUser,
    SpecialVehicle,
    RoadSideUnit,
    Unknown;

    val icon: String get() = "station-${name.lowercase()}"

    companion object {
        fun forStationType(stationType: Int): StationIconGroup = when (stationType) {
            5 -> Car
            6, 7, 8, 9 -> TruckOrBus
            11 -> Tram
            1, 2, 3, 4, 12, 13 -> VulnerableRoadUser
            10, 14 -> SpecialVehicle
            15 -> RoadSideUnit
            else -> Unknown
        }
    }
}
