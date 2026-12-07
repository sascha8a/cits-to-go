package org.opentrafficmap.citstogo.intersection

import org.opentrafficmap.citstogo.ui.DevicePosition

/**
 * An intersection around (0, 0), right-hand traffic, coordinates in cm east and north. The southern arm (travelling
 * north) has a left-turn lane 6, a straight-and-right lane 1, a bike lane 10 and a tram lane 11. The eastern arm
 * (travelling west) has only the vehicle lane 14.
 */
internal object DriverFixtures {
    val key = IntersectionKey(null, 7)

    val map = MapIntersection(
        key = key,
        name = "test",
        revision = 1,
        latitude = 480_000_000,
        longitude = 160_000_000,
        laneWidthCm = 350,
        receivedAtMs = 0L,
        lanes = listOf(
            lane(
                1, LaneType.Vehicle, approach = 1, 300 to -1_000, 300 to -8_000,
                connections = listOf(connection(3, group = 1), connection(5, group = 1)),
            ),
            lane(6, LaneType.Vehicle, approach = 1, 0 to -1_000, 0 to -8_000, connections = listOf(connection(4, group = 2))),
            lane(2, LaneType.Vehicle, approach = 2, -200 to 1_000, -200 to 8_000),
            lane(3, LaneType.Vehicle, approach = null, 300 to 1_000, 300 to 8_000, ingress = false),
            lane(4, LaneType.Vehicle, approach = null, -1_000 to 200, -8_000 to 200, ingress = false),
            lane(5, LaneType.Vehicle, approach = null, 1_000 to -200, 8_000 to -200, ingress = false),
            lane(10, LaneType.Bike, approach = 1, 650 to -1_000, 650 to -8_000, connections = listOf(connection(3, group = 3))),
            lane(11, LaneType.TrackedVehicle, approach = 1, -350 to -1_000, -350 to -8_000),
            lane(12, LaneType.Crosswalk, approach = null, -800 to -1_200, 800 to -1_200),
            lane(14, LaneType.Vehicle, approach = 3, 1_000 to 200, 8_000 to 200, connections = listOf(connection(4, group = 4))),
        ),
    )

    fun position(
        xCm: Float,
        yCm: Float,
        headingDeg: Float = 0f,
        speed: Float? = 8f,
        timeMs: Long = 0L,
        accuracyM: Float = 4f,
    ): DevicePosition {
        val (lat, lon) = map.latLonOfIntersectionCm(Float2(xCm, yCm))
        return DevicePosition(
            latitudeE7 = (lat * 10_000_000.0).toInt(),
            longitudeE7 = (lon * 10_000_000.0).toInt(),
            accuracyM = accuracyM,
            speedMetersPerSecond = speed,
            heading = (headingDeg * 10).toInt(),
            hasHeading = speed != null,
            timeMs = timeMs,
        )
    }

    fun connection(target: Int, group: Int, maneuvers: Int = 0) =
        LaneConnection(target, signalGroup = group, connectionId = null, remoteIntersection = null, maneuvers = maneuvers)

    fun lane(
        id: Int,
        type: LaneType,
        approach: Int?,
        vararg points: Pair<Int, Int>,
        ingress: Boolean = true,
        connections: List<LaneConnection> = emptyList(),
    ) = MapLane(
        id = id,
        ingressApproach = approach.takeIf { ingress },
        egressApproach = approach.takeIf { !ingress },
        laneType = type,
        ingress = ingress,
        egress = !ingress,
        nodes = points.mapIndexed { index, (x, y) -> LaneNode(x, y, stopLine = index == 0) },
        connections = connections,
    )

    // moy 60 is minute 0 of the hour, so 10 000 ms is TimeMark 100.
    fun spat(vararg groups: Pair<Int, List<SignalEvent>>, receivedAtMs: Long = 1_000L) = SpatIntersection(
        key = key,
        revision = 1,
        moy = 60,
        timestampMs = 10_000,
        movements = groups.map { (group, events) -> SignalMovement(group, events, emptyList()) },
        receivedAtMs = receivedAtMs,
    )

    fun red(end: Int) = SignalEvent(MovementPhaseState.StopAndRemain, end, end, end, null)

    fun green(end: Int) = SignalEvent(MovementPhaseState.ProtectedAllowed, end, end, end, null)
}
