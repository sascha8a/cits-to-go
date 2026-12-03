package org.opentrafficmap.citstogo.ui.intersection

import androidx.compose.ui.geometry.Offset
import org.opentrafficmap.citstogo.intersection.ConnectionTapTarget
import org.opentrafficmap.citstogo.intersection.Float2
import org.opentrafficmap.citstogo.intersection.LaneConnection
import org.opentrafficmap.citstogo.intersection.LaneConnector
import org.opentrafficmap.citstogo.intersection.LaneNode
import org.opentrafficmap.citstogo.intersection.MapIntersection
import org.opentrafficmap.citstogo.intersection.MapLane
import org.opentrafficmap.citstogo.intersection.cubicBezierPolyline
import org.opentrafficmap.citstogo.intersection.distanceToPolyline
import org.opentrafficmap.citstogo.intersection.laneConnector
import org.opentrafficmap.citstogo.intersection.movementByLanePair
import org.opentrafficmap.citstogo.intersection.nearestConnectionTarget
import org.opentrafficmap.citstogo.intersection.nextSremSelection
import org.opentrafficmap.citstogo.intersection.positionInIntersectionCm
import org.opentrafficmap.citstogo.intersection.roadConnectionControlPoints
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.ui.DevicePosition

internal fun clampIntersectionPan(pan: Offset, zoom: Float, width: Float, height: Float): Offset {
    if (zoom <= 1.0001f || width <= 0f || height <= 0f) return Offset.Zero
    return Offset(pan.x.coerceIn(width - width * zoom, 0f), pan.y.coerceIn(height - height * zoom, 0f))
}

internal fun lanePairKey(first: Int, second: Int): Pair<Int, Int> =
    minOf(first, second) to maxOf(first, second)

internal data class IntersectionBounds(val minX: Float, val maxX: Float, val minY: Float, val maxY: Float)

internal class IntersectionProjection(
    val bounds: IntersectionBounds,
    private val scale: Float,
    private val height: Float,
    private val zoom: Float,
    private val pan: Offset,
    private val padding: Float,
) {
    val pixelsPerCm: Float get() = scale * zoom

    fun point(xCm: Float, yCm: Float): Offset = Offset(
        (padding + (xCm - bounds.minX) * scale) * zoom + pan.x,
        (height - padding - (yCm - bounds.minY) * scale) * zoom + pan.y,
    )

    fun point(node: LaneNode): Offset = point(node.xCm.toFloat(), node.yCm.toFloat())
}

internal data class IntersectionConnector(
    val lane: MapLane,
    val target: MapLane,
    val connection: LaneConnection,
    private val geometry: LaneConnector,
) {
    val lanePair = lanePairKey(lane.id, target.id)

    fun project(projection: IntersectionProjection, controlDistancePx: Float): ProjectedConnector {
        fun project(point: Float2) = projection.point(point.x, point.y)
        val start = project(geometry.start)
        val startAdjacent = project(geometry.startAdjacent)
        val end = project(geometry.end)
        val endAdjacent = project(geometry.endAdjacent)
        val controls = roadConnectionControlPoints(
            start.x, start.y, startAdjacent.x, startAdjacent.y,
            end.x, end.y, endAdjacent.x, endAdjacent.y, controlDistancePx,
        )
        return ProjectedConnector(start, Offset(controls.startX, controls.startY), Offset(controls.endX, controls.endY), end)
    }
}

internal data class ProjectedConnector(val start: Offset, val control1: Offset, val control2: Offset, val end: Offset) {
    fun polyline() = cubicBezierPolyline(start.float2(), control1.float2(), control2.float2(), end.float2())
}

/** Static MAPEM geometry is shared by the canvas and its tap targets. */
internal class IntersectionGeometry(private val map: MapIntersection) {
    private val bounds = map.lanes.flatMap { it.nodes }.takeIf { it.isNotEmpty() }?.let { nodes ->
        IntersectionBounds(
            nodes.minOf { it.xCm }.toFloat(), nodes.maxOf { it.xCm }.toFloat(),
            nodes.minOf { it.yCm }.toFloat(), nodes.maxOf { it.yCm }.toFloat(),
        )
    }

    val connectors: List<IntersectionConnector> = buildList {
        val lanes = map.lanes.associateBy { it.id }
        val seen = mutableSetOf<Pair<Int, Int>>()
        for (lane in map.lanes) {
            for (connection in lane.connections) {
                if (connection.remoteIntersection != null) continue
                val target = lanes[connection.laneId] ?: continue
                if (lane.nodes.size < 2 || target.nodes.size < 2) continue
                if (!seen.add(lanePairKey(lane.id, target.id))) continue
                val shape = laneConnector(lane, target) ?: continue
                add(IntersectionConnector(lane, target, connection, shape))
            }
        }
    }

    fun project(width: Float, height: Float, zoom: Float, pan: Offset, paddingPx: Float): IntersectionProjection? {
        val bounds = bounds ?: return null
        if (width <= 0f || height <= 0f) return null
        val spanX = (bounds.maxX - bounds.minX).coerceAtLeast(1f)
        val spanY = (bounds.maxY - bounds.minY).coerceAtLeast(1f)
        val padding = paddingPx.coerceAtMost((minOf(width, height) - 1f).coerceAtLeast(0f) / 2f)
        val scale = minOf((width - padding * 2f) / spanX, (height - padding * 2f) / spanY)
        return IntersectionProjection(bounds, scale, height, zoom, pan, padding)
    }

    fun selectAt(
        profile: SremProfile,
        selectedLaneIds: List<Int>,
        projection: IntersectionProjection,
        tap: Offset,
        laneSlopPx: Float,
        connectionSlopPx: Float,
        controlDistancePx: Float,
    ): List<Int>? {
        val selected = selectedLaneIds.singleOrNull()
        if (selected != null) {
            val targets = connectors.mapNotNull { connector ->
                val other = when (selected) {
                    connector.lane.id -> connector.target.id
                    connector.target.id -> connector.lane.id
                    else -> return@mapNotNull null
                }
                val movement = movementByLanePair(map, profile, selected, other) ?: return@mapNotNull null
                ConnectionTapTarget(movement, connector.project(projection, controlDistancePx).polyline())
            }
            nearestConnectionTarget(targets, tap.float2(), connectionSlopPx)?.let { return it.movement.lanePair }
        }
        val lane = map.lanes.asSequence()
            .filter { it.nodes.size >= 2 }
            .map { lane ->
                lane to distanceToPolyline(tap.float2(), lane.nodes.map { projection.point(it).float2() })
            }
            .filter { (_, distance) -> distance <= laneSlopPx }
            .minByOrNull { it.second }?.first ?: return null
        return nextSremSelection(map, profile, selectedLaneIds, lane.id)
    }
}

internal fun DevicePosition.toIntersectionOffsetCm(map: MapIntersection): Offset =
    map.positionInIntersectionCm(latitudeE7, longitudeE7).let { Offset(it.x, it.y) }

private fun Offset.float2() = Float2(x, y)
