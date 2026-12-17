package org.opentrafficmap.citstogo.intersection

import org.opentrafficmap.citstogo.srem.SremProfile
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** The lanes of one arm that lead into an intersection together, for one kind of road user. */
internal data class Approach(val key: IntersectionKey, val lanes: List<MapLane>) {
    val id: Pair<IntersectionKey, Int> get() = key to lanes.minOf { it.id }
    val laneIds: Set<Int> get() = lanes.mapTo(mutableSetOf()) { it.id }

    /** The lane in the middle of the arm, which the position is drawn on: the actual lane is not known from GNSS. */
    val middleLane: MapLane
        get() {
            val heading = Math.toRadians(lanes.first().travelHeadingDeg())
            // Offset of each stop line to the right of the direction of travel.
            fun offset(lane: MapLane) =
                lane.nodes[0].xCm * kotlin.math.cos(heading) - lane.nodes[0].yCm * kotlin.math.sin(heading)
            return lanes.sortedBy(::offset)[(lanes.size - 1) / 2]
        }
}

private const val SAME_ARM_HEADING_DEG = 25.0
private const val SAME_ARM_STOP_LINE_CM = 2_000.0

/** Compass heading of travel at the stop line; node 0 of an ingress lane is at the stop line. */
internal fun MapLane.travelHeadingDeg(): Double {
    val to = nodes[0]
    val from = nodes[1]
    val degrees = Math.toDegrees(atan2((to.xCm - from.xCm).toDouble(), (to.yCm - from.yCm).toDouble()))
    return (degrees + 360.0) % 360.0
}

internal fun angleDifferenceDeg(a: Double, b: Double): Double {
    val d = abs(a - b) % 360.0
    return if (d > 180.0) 360.0 - d else d
}

/**
 * The approaches of [map] for [profile]. Pedestrians get one per crosswalk or sidewalk. A cyclist uses the bike
 * lanes of an arm, or its vehicle lanes where it has none.
 */
internal fun approaches(map: MapIntersection, profile: SremProfile): List<Approach> {
    val usable = map.lanes.filter { it.nodes.size >= 2 }
    if (profile == SremProfile.PEDESTRIAN) {
        val selectable = usable.filter { it.isSelectableFor(profile) }
        // A sidewalk only stands in for a crossing where the map has none; it must not win over one.
        val crossings = selectable.filter { it.laneType == LaneType.Crosswalk }
        return (crossings.ifEmpty { selectable }).map { Approach(map.key, listOf(it)) }
    }
    val bicycle = profile == SremProfile.BICYCLE
    val ingress = usable.filter {
        it.ingress && (it.isSelectableFor(profile) || bicycle && it.laneType == LaneType.Vehicle)
    }
    return arms(ingress).map { lanes ->
        val own = lanes.filter { it.isSelectableFor(profile) }
        Approach(map.key, own.ifEmpty { lanes })
    }
}

/** The arm that lane [laneId] of [map] belongs to for [profile]; null when the lane is no arm's ingress for it. */
internal fun armOfLane(map: MapIntersection, profile: SremProfile, laneId: Int): Approach? =
    approaches(map, profile).firstOrNull { laneId in it.laneIds }

/** Groups by the MAPEM approach id; lanes without one join an arm that runs the same way next to them. */
private fun arms(lanes: List<MapLane>): List<List<MapLane>> {
    val arms = lanes.filter { it.ingressApproach != null }
        .groupBy { it.ingressApproach }
        .values.map { it.toMutableList() }
        .toMutableList()
    for (lane in lanes.filter { it.ingressApproach == null }) {
        val arm = arms.firstOrNull { arm -> arm.any { it.runsAlongside(lane) } }
        if (arm != null) arm.add(lane) else arms.add(mutableListOf(lane))
    }
    return arms
}

private fun MapLane.runsAlongside(other: MapLane): Boolean =
    angleDifferenceDeg(travelHeadingDeg(), other.travelHeadingDeg()) <= SAME_ARM_HEADING_DEG &&
        hypot(
            (nodes[0].xCm - other.nodes[0].xCm).toDouble(),
            (nodes[0].yCm - other.nodes[0].yCm).toDouble(),
        ) <= SAME_ARM_STOP_LINE_CM

/** The lanes the Driver View draws for [profile]. */
internal fun visibleLaneIds(map: MapIntersection, profile: SremProfile): Set<Int> {
    val own = selectableLaneIds(map, profile)
    if (profile != SremProfile.BICYCLE) return own
    // The vehicle lanes a cyclist falls back to, and where they lead.
    val ridden = approaches(map, profile).flatMap { it.lanes }
    return own + ridden.map { it.id } +
        ridden.flatMap { lane -> lane.connections.filter { it.remoteIntersection == null }.map { it.laneId } }
}
