package org.opentrafficmap.citstogo.protocol

/** CDD StationType codes the app can send as. [label] names every received code. */
enum class StationType(val code: Int) {
    PEDESTRIAN(1),
    CYCLIST(2),
    MOPED(3),
    MOTORCYCLE(4),
    PASSENGER_CAR(5),
    BUS(6),
    LIGHT_TRUCK(7),
    HEAVY_TRUCK(8),
    TRAILER(9),
    SPECIAL_VEHICLE(10),
    TRAM(11),
    ROAD_SIDE_UNIT(15);

    companion object {
        val selectable: List<StationType> = entries.filterNot { it == TRAILER || it == ROAD_SIDE_UNIT }

        fun fromCode(code: Int): StationType =
            entries.firstOrNull { it.code == code } ?: PEDESTRIAN

        fun selectableFromCode(code: Int): StationType {
            val stationType = fromCode(code)
            return if (stationType in selectable) stationType else PEDESTRIAN
        }

        fun label(code: Int): String = labels.getOrNull(code) ?: "Unknown ($code)"

        private val labels = listOf(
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
    }
}
