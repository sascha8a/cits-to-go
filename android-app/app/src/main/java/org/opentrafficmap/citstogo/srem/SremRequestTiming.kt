package org.opentrafficmap.citstogo.srem

import org.opentrafficmap.citstogo.ui.DevicePosition
import org.opentrafficmap.citstogo.intersection.MapIntersection
import org.opentrafficmap.citstogo.intersection.distanceToPolyline
import org.opentrafficmap.citstogo.intersection.Float2
import org.opentrafficmap.citstogo.intersection.positionInIntersectionCm

internal fun DevicePosition.isFreshForSrem(nowMs: Long = System.currentTimeMillis()): Boolean =
    timeMs in (nowMs - 5_000L)..(nowMs + 1_000L)

internal fun sremPackageRequestTimeMs(
    map: MapIntersection,
    inboundLaneId: Int,
    position: DevicePosition,
    profile: SremProfile,
    nowMs: Long,
): Long {
    val nodes = map.lanes.firstOrNull { it.id == inboundLaneId }?.nodes
    val distanceMeters = if (nodes.isNullOrEmpty()) {
        map.distanceTo(position.latitudeE7, position.longitudeE7)
    } else {
        val point = map.positionInIntersectionCm(position.latitudeE7, position.longitudeE7)
        distanceToPolyline(point, nodes.map { Float2(it.xCm.toFloat(), it.yCm.toFloat()) }) / 100.0
    }
    return estimateSremRequestTimeMs(nowMs, distanceMeters, position.speedMetersPerSecond, profile)
}
