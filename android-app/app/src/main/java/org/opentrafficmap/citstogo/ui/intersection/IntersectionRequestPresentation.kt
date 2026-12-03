package org.opentrafficmap.citstogo.ui.intersection

import org.opentrafficmap.citstogo.data.SremPhase
import org.opentrafficmap.citstogo.data.SremState
import org.opentrafficmap.citstogo.intersection.IntersectionSnapshot
import org.opentrafficmap.citstogo.intersection.MapIntersection
import org.opentrafficmap.citstogo.intersection.MovementPhaseState
import org.opentrafficmap.citstogo.intersection.SpatIntersection
import org.opentrafficmap.citstogo.intersection.isSelectableFor
import org.opentrafficmap.citstogo.intersection.movementByLanePair
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.srem.isFreshForSrem
import org.opentrafficmap.citstogo.ui.DevicePosition
import org.opentrafficmap.citstogo.ui.IntersectionScreenStatus
import org.opentrafficmap.citstogo.ui.SremRequestUiState

internal data class IntersectionRequestPresentation(
    val state: SremRequestUiState,
    val pair: List<Int>?,
    val detail: String,
) {
    val canSubmit get() = state == SremRequestUiState.Ready && pair != null
}

internal fun validIntersectionSelection(map: MapIntersection?, profile: SremProfile, lanes: List<Int>): List<Int> {
    val first = lanes.firstOrNull() ?: return emptyList()
    if (map == null || map.lanes.none { it.id == first && it.isSelectableFor(profile) }) return emptyList()
    return when (lanes.size) {
        1 -> lanes
        2 -> movementByLanePair(map, profile, first, lanes[1])?.lanePair.orEmpty()
        else -> emptyList()
    }
}

/** Project one selected movement; an unrelated request cannot supply its status or details. */
internal fun intersectionRequestPresentation(
    status: IntersectionScreenStatus,
    snapshot: IntersectionSnapshot,
    lanes: List<Int>,
    txApproved: Boolean,
    position: DevicePosition?,
    nowMs: Long,
): IntersectionRequestPresentation {
    val pair = lanes.takeIf { it.size == 2 }
    if (pair == null) {
        val state = if (lanes.isEmpty()) SremRequestUiState.SelectFirst else SremRequestUiState.SelectSecond
        return IntersectionRequestPresentation(state, null, state.detail)
    }
    val map = snapshot.map
    val request = status.srem.takeIf {
        // Idle carries no request, and region may be absent from older messages.
        it.phase != SremPhase.Idle && map != null &&
            (it.region == null || it.region == map.key.region) && it.intersectionId == map.key.id &&
            it.inboundLaneId == pair[0] && it.outboundLaneId == pair[1]
    }
    val movementActive = isSelectedMovementActive(map, pair, snapshot.spat)
    val state = when (request?.phase) {
        SremPhase.Failed -> SremRequestUiState.Failed
        SremPhase.Rejected -> SremRequestUiState.Rejected
        SremPhase.Granted -> if (movementActive) SremRequestUiState.WalkActive else SremRequestUiState.Granted
        SremPhase.Acknowledged -> SremRequestUiState.Acknowledged
        SremPhase.Processing -> SremRequestUiState.Processing
        SremPhase.WatchOtherTraffic -> SremRequestUiState.WatchOtherTraffic
        SremPhase.UnknownResponse -> SremRequestUiState.UnknownResponse
        SremPhase.Queued -> SremRequestUiState.Queued
        SremPhase.Transmitted -> SremRequestUiState.Transmitted
        SremPhase.TimedOut -> SremRequestUiState.TimedOut
        null, SremPhase.Idle -> when {
            movementActive -> SremRequestUiState.WalkActive
            map != null && status.connected && txApproved && position?.isFreshForSrem(nowMs) == true ->
                SremRequestUiState.Ready
            else -> SremRequestUiState.NotReady
        }
    }
    return IntersectionRequestPresentation(state, pair, requestDetail(state, request, map, nowMs))
}

private fun requestDetail(state: SremRequestUiState, request: SremState?, map: MapIntersection?, nowMs: Long): String {
    val base = request?.summary?.takeUnless { state == SremRequestUiState.WalkActive || it.isBlank() } ?: state.detail
    return listOfNotNull(
        base,
        request?.requestId?.let { "request $it" },
        request?.updatedAtMs?.takeIf { it > 0L }?.let { "last ${formatIntersectionAge(it, nowMs)}" },
        map?.key?.let { "intersection $it" },
    ).joinToString(" • ")
}

private fun isSelectedMovementActive(map: MapIntersection?, pair: List<Int>, spat: SpatIntersection?): Boolean {
    val first = map?.lanes?.firstOrNull { it.id == pair[0] } ?: return false
    val second = map.lanes.firstOrNull { it.id == pair[1] } ?: return false
    val signalGroup = first.connections.firstOrNull { it.remoteIntersection == null && it.laneId == second.id }?.signalGroup
        ?: second.connections.firstOrNull { it.remoteIntersection == null && it.laneId == first.id }?.signalGroup
        ?: return false
    val movement = spat?.movementsBySignalGroup?.get(signalGroup)?.currentEvent?.state
    return movement == MovementPhaseState.PermissiveAllowed || movement == MovementPhaseState.ProtectedAllowed
}

internal fun formatIntersectionAge(updatedAtMs: Long, nowMs: Long): String {
    val ageSeconds = ((nowMs - updatedAtMs).coerceAtLeast(0L) / 1_000L)
    return when {
        ageSeconds < 2L -> "just now"
        ageSeconds < 60L -> "${ageSeconds}s ago"
        else -> "${ageSeconds / 60L}m ${ageSeconds % 60L}s ago"
    }
}
