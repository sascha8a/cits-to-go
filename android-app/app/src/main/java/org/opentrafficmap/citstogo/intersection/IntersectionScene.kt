package org.opentrafficmap.citstogo.intersection

/** A `connectsTo` connection to draw between two lanes, with the endpoints to join. */
internal data class SceneConnector(
    val lane: MapLane,
    val target: MapLane,
    val connection: LaneConnection,
    val shape: LaneConnector,
) {
    fun signalized(spat: SpatIntersection?): Boolean =
        connection.signalGroup?.let { spat?.movementsBySignalGroup?.containsKey(it) } == true

    val tram: Boolean get() = lane.laneType == LaneType.TrackedVehicle || target.laneType == LaneType.TrackedVehicle

    fun phase(spat: SpatIntersection?): MovementPhaseState? =
        connection.signalGroup?.let { spat?.movementsBySignalGroup?.get(it)?.currentEvent?.state }
}

/** What of an intersection is drawn, in drawing order; every renderer starts from this. */
internal data class IntersectionScene(val lanes: List<MapLane>, val connectors: List<SceneConnector>)

/** @param visibleLaneIds restricts the scene to these lanes; null draws everything. */
internal fun intersectionScene(map: MapIntersection, visibleLaneIds: Set<Int>? = null): IntersectionScene {
    fun visible(lane: MapLane) = lane.nodes.size >= 2 && (visibleLaneIds == null || lane.id in visibleLaneIds)
    val byId = map.lanes.associateBy { it.id }
    val seen = mutableSetOf<Pair<Int, Int>>()
    val connectors = buildList {
        for (lane in map.lanes) {
            if (!visible(lane)) continue
            for (connection in lane.connections) {
                if (connection.remoteIntersection != null) continue
                val target = byId[connection.laneId]?.takeIf(::visible) ?: continue
                if (!seen.add(minOf(lane.id, target.id) to maxOf(lane.id, target.id))) continue
                val shape = laneConnector(lane, target) ?: continue
                add(SceneConnector(lane, target, connection, shape))
            }
        }
    }
    return IntersectionScene(map.lanes.filter(::visible).sortedBy { it.laneType.renderOrder() }, connectors)
}
