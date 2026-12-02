package org.opentrafficmap.citstogo.intersection

import org.opentrafficmap.citstogo.srem.SremProfile

/** A selected inbound/outbound lane pair, whether picked by tapping two lanes or a connection. */
internal data class SelectedMovement(
    val inboundLaneId: Int,
    val connectionId: Int?,
    val outboundLaneId: Int,
) {
    val lanePair: List<Int> get() = listOf(inboundLaneId, outboundLaneId)
}

/** The inbound lane is the one whose `connectsTo` references the other. Null if incompatible or unconnected. */
internal fun movementByLanePair(
    map: MapIntersection,
    profile: SremProfile,
    firstLaneId: Int,
    secondLaneId: Int,
): SelectedMovement? {
    val lanes = map.lanes.associateBy { it.id }
    val first = lanes[firstLaneId] ?: return null
    val second = lanes[secondLaneId] ?: return null
    if (firstLaneId == secondLaneId) return null
    if (!first.isSelectableFor(profile) || !second.isSelectableFor(profile)) return null

    val firstToSecond = first.connections.firstOrNull {
        it.remoteIntersection == null && it.laneId == second.id
    }
    val secondToFirst = second.connections.firstOrNull {
        it.remoteIntersection == null && it.laneId == first.id
    }
    return when {
        firstToSecond != null -> SelectedMovement(first.id, firstToSecond.connectionId, second.id)
        secondToFirst != null -> SelectedMovement(second.id, secondToFirst.connectionId, first.id)
        else -> null
    }
}

/** Null unless the connection is local, its destination exists, and both lanes are compatible. */
internal fun movementByConnection(
    map: MapIntersection,
    profile: SremProfile,
    inboundLaneId: Int,
    connection: LaneConnection,
): SelectedMovement? {
    if (connection.remoteIntersection != null) return null
    val lanes = map.lanes.associateBy { it.id }
    val inbound = lanes[inboundLaneId] ?: return null
    val outbound = lanes[connection.laneId] ?: return null
    if (!inbound.isSelectableFor(profile) || !outbound.isSelectableFor(profile)) return null
    return SelectedMovement(inbound.id, connection.connectionId, outbound.id)
}

internal fun outgoingConnectionMovements(
    map: MapIntersection,
    profile: SremProfile,
    inboundLaneId: Int,
): List<SelectedMovement> {
    val inbound = map.lanes.firstOrNull { it.id == inboundLaneId } ?: return emptyList()
    if (!inbound.isSelectableFor(profile)) return emptyList()
    return inbound.connections.mapNotNull { connection ->
        movementByConnection(map, profile, inboundLaneId, connection)
    }
}

/**
 * Movements through connections touching [selectedLaneId] in either direction, since the renderer
 * highlights both incoming and outgoing connectors.
 */
internal fun incidentConnectionMovements(
    map: MapIntersection,
    profile: SremProfile,
    selectedLaneId: Int,
): List<SelectedMovement> {
    val selected = map.lanes.firstOrNull { it.id == selectedLaneId } ?: return emptyList()
    if (!selected.isSelectableFor(profile)) return emptyList()

    val byPair = LinkedHashMap<Pair<Int, Int>, SelectedMovement>()
    outgoingConnectionMovements(map, profile, selectedLaneId)
        .forEach { movement -> byPair[movement.inboundLaneId to movement.outboundLaneId] = movement }

    map.lanes.forEach { other ->
        if (other.id == selectedLaneId) return@forEach
        other.connections.forEach { connection ->
            if (connection.remoteIntersection == null && connection.laneId == selectedLaneId) {
                movementByConnection(map, profile, other.id, connection)
                    ?.let { movement -> byPair.putIfAbsent(movement.inboundLaneId to movement.outboundLaneId, movement) }
            }
        }
    }
    return byPair.values.toList()
}

/** Lane-selection state machine; taps on incompatible lanes are ignored. */
internal fun nextSremSelection(
    map: MapIntersection,
    profile: SremProfile,
    selectedLaneIds: List<Int>,
    tappedLaneId: Int,
): List<Int> {
    val tapped = map.lanes.firstOrNull { it.id == tappedLaneId } ?: return selectedLaneIds
    if (!tapped.isSelectableFor(profile)) return selectedLaneIds
    if (selectedLaneIds.isEmpty()) return listOf(tapped.id)
    val firstLaneId = selectedLaneIds.first()
    if (tapped.id == firstLaneId) return emptyList()
    if (selectedLaneIds.size == 1) {
        val movement = movementByLanePair(map, profile, firstLaneId, tapped.id)
        if (movement != null) return movement.lanePair
    }
    return listOf(tapped.id)
}

/** A connection in screen space for hit-testing; [polyline] samples the rendered Bézier. */
internal data class ConnectionTapTarget(
    val movement: SelectedMovement,
    val polyline: List<Float2>,
)

internal fun nearestConnectionTarget(
    targets: List<ConnectionTapTarget>,
    tap: Float2,
    slopPx: Float,
): ConnectionTapTarget? = targets
    .mapNotNull { target -> distanceToPolyline(tap, target.polyline).let { distance -> target to distance } }
    .filter { (_, distance) -> distance <= slopPx }
    .minByOrNull { (_, distance) -> distance }
    ?.first
