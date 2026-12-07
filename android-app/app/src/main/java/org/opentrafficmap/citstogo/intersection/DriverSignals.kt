package org.opentrafficmap.citstogo.intersection

import org.opentrafficmap.citstogo.R
import kotlin.math.atan2

/** In the order the tiles are shown, left to right. */
internal enum class TurnDirection { UTurn, Left, Straight, Right, Other }

internal enum class SignalColor { Red, RedAmber, Green, Amber, Flashing, Dark, Unknown }

/** How much the timing in a SPATEM event can be trusted, which decides how the countdown is worded. */
internal enum class TimingQuality {
    /** A likely time, or min = max. */
    Exact,

    /** Only a min..max window. */
    Range,

    /** Only a minimum: the phase lasts at least this long. */
    MinimumOnly,

    /** No usable timing. */
    Unknown,
}

/** One signal ahead, for all the directions that currently show the same. */
internal data class DriverSignal(
    /** Ordered left to right, never empty. */
    val turns: List<TurnDirection>,
    val phase: MovementPhaseState,
    val color: SignalColor,
    /** Seconds until the phase ends; null when unknown. */
    val lowSeconds: Long?,
    val highSeconds: Long?,
    val quality: TimingQuality,
    /** True when the countdown targets the start of green (the signal is currently not green). */
    val countsToGreen: Boolean,
    val stale: Boolean,
)

private const val STALE_AFTER_MS = 2_000L
private const val STRAIGHT_LIMIT_DEG = 30.0
private const val UTURN_LIMIT_DEG = 150.0

internal fun MovementPhaseState.color(): SignalColor = when (this) {
    MovementPhaseState.StopAndRemain -> SignalColor.Red
    MovementPhaseState.PreMovement -> SignalColor.RedAmber
    MovementPhaseState.PermissiveAllowed, MovementPhaseState.ProtectedAllowed -> SignalColor.Green
    MovementPhaseState.PermissiveClearance, MovementPhaseState.ProtectedClearance -> SignalColor.Amber
    MovementPhaseState.StopThenProceed, MovementPhaseState.CautionConflictingTraffic -> SignalColor.Flashing
    MovementPhaseState.Dark -> SignalColor.Dark
    MovementPhaseState.Unavailable, MovementPhaseState.Unknown -> SignalColor.Unknown
}

/** The Driver View card colour. Red-and-amber still means stop, so it is red. */
internal fun SignalColor.cardColorResId(): Int = when (this) {
    SignalColor.Red, SignalColor.RedAmber -> R.color.driver_card_red
    SignalColor.Green -> R.color.driver_card_green
    SignalColor.Amber, SignalColor.Flashing -> R.color.driver_card_amber
    SignalColor.Dark, SignalColor.Unknown -> R.color.driver_card_inactive
}

internal fun SpatIntersection.isStale(nowMs: Long): Boolean = nowMs - receivedAtMs > STALE_AFTER_MS

private val SignalColor.isGreen get() = this == SignalColor.Green

/**
 * Every signal of the lanes [laneIds], left to right. Which of the lanes the device is on is not known, so each
 * direction is listed; signal groups that currently show exactly the same are one entry.
 */
internal fun driverSignals(
    map: MapIntersection,
    spat: SpatIntersection?,
    laneIds: Set<Int>,
    nowMs: Long,
): List<DriverSignal> {
    val lanesById = map.lanes.associateBy { it.id }
    val turnsByGroup = sortedMapOf<Int, MutableSet<TurnDirection>>()
    for (lane in map.lanes.filter { it.id in laneIds }) {
        for (connection in lane.connections) {
            val group = connection.signalGroup ?: continue
            if (connection.remoteIntersection != null) continue
            turnsByGroup.getOrPut(group) { mutableSetOf() }
                .addAll(turns(lane, connection, lanesById[connection.laneId]))
        }
    }
    return turnsByGroup
        .map { (group, turns) -> signalFor(group, turns.sorted(), spat, nowMs) }
        .groupBy { it.copy(turns = emptyList(), phase = MovementPhaseState.Unknown) }
        .values
        .map { same -> same.first().copy(turns = same.flatMap { it.turns }.distinct().sorted()) }
        .sortedBy { it.turns.first() }
}

private fun signalFor(group: Int, turns: List<TurnDirection>, spat: SpatIntersection?, nowMs: Long): DriverSignal {
    val events = spat?.movementsBySignalGroup?.get(group)?.events.orEmpty()
    val current = events.firstOrNull()
    val phase = current?.state ?: MovementPhaseState.Unavailable
    val color = phase.color()
    val stale = spat == null || spat.isStale(nowMs)

    // The target is the end of the last non-green event before the first green one; with only the current
    // event listed, its end is the best statement available.
    val countsToGreen = !color.isGreen && color != SignalColor.Dark && color != SignalColor.Unknown
    val target = when {
        current == null -> null
        countsToGreen -> {
            val firstGreen = events.indexOfFirst { it.state.color().isGreen }
            if (firstGreen > 0) events[firstGreen - 1] else current
        }
        else -> current
    }
    val min = spat?.secondsUntilTimeMark(target?.minEndTime, nowMs)
    val max = spat?.secondsUntilTimeMark(target?.maxEndTime, nowMs)
    val likely = spat?.secondsUntilTimeMark(target?.likelyTime, nowMs)

    val (low, high, quality) = when {
        likely != null -> Triple(likely, likely, TimingQuality.Exact)
        min != null && max != null && min == max -> Triple(min, max, TimingQuality.Exact)
        min != null && max != null -> Triple(minOf(min, max), maxOf(min, max), TimingQuality.Range)
        min != null -> Triple(min, null, TimingQuality.MinimumOnly)
        else -> Triple(null, null, TimingQuality.Unknown)
    }
    return DriverSignal(turns, phase, color, low, high, quality, countsToGreen, stale)
}

/** The MAPEM maneuver bits where sent, otherwise the angle between the two lanes. */
private fun turns(ingress: MapLane, connection: LaneConnection, egress: MapLane?): List<TurnDirection> {
    val sent = listOf(
        Maneuver.U_TURN to TurnDirection.UTurn,
        Maneuver.LEFT to TurnDirection.Left,
        Maneuver.STRAIGHT to TurnDirection.Straight,
        Maneuver.RIGHT to TurnDirection.Right,
    ).filter { (bit, _) -> connection.maneuvers and bit != 0 }.map { it.second }
    return sent.ifEmpty { listOf(egress?.let { turnByGeometry(ingress, it) } ?: TurnDirection.Other) }
}

private fun turnByGeometry(ingress: MapLane, egress: MapLane): TurnDirection {
    if (ingress.laneType == LaneType.Crosswalk || ingress.laneType == LaneType.Sidewalk) return TurnDirection.Other
    if (ingress.nodes.size < 2 || egress.nodes.size < 2) return TurnDirection.Other
    val from = egress.nodes[0]
    val to = egress.nodes[1]
    val outHeading = Math.toDegrees(atan2((to.xCm - from.xCm).toDouble(), (to.yCm - from.yCm).toDouble()))
    var diff = outHeading - ingress.travelHeadingDeg()
    while (diff > 180.0) diff -= 360.0
    while (diff <= -180.0) diff += 360.0
    return when {
        kotlin.math.abs(diff) <= STRAIGHT_LIMIT_DEG -> TurnDirection.Straight
        kotlin.math.abs(diff) >= UTURN_LIMIT_DEG -> TurnDirection.UTurn
        diff > 0 -> TurnDirection.Right
        else -> TurnDirection.Left
    }
}
