package org.opentrafficmap.citstogo.intersection

import org.opentrafficmap.citstogo.R

/** How a lane type looks, shared by the Intersection View canvas and the Driver View map. Sizes in dp. */
internal data class LaneStyle(
    val colorRes: Int,
    val widthDp: Float,
    /** Dash and gap lengths; null for a solid line. */
    val dashDp: List<Float>? = null,
    val backingWidthDp: Float? = null,
    val backingAlpha: Float = 0.84f,
    /** A gap down the middle, which turns a tram lane into a pair of rails. */
    val centerGapDp: Float? = null,
    val unsignalizedAlpha: Float = 0.72f,
)

internal fun LaneType.style(): LaneStyle = when (this) {
    LaneType.Vehicle -> LaneStyle(R.color.lane_vehicle, 4.5f, unsignalizedAlpha = 0.58f)
    LaneType.Crosswalk -> LaneStyle(
        R.color.lane_crosswalk, 5f, listOf(10f, 8f), backingWidthDp = 8f, backingAlpha = 0.76f, unsignalizedAlpha = 0.76f,
    )
    LaneType.Bike -> LaneStyle(
        R.color.lane_bike, 3.5f, listOf(2f, 7f), backingWidthDp = 5.5f, backingAlpha = 0.58f, unsignalizedAlpha = 0.42f,
    )
    LaneType.Sidewalk -> LaneStyle(
        R.color.lane_sidewalk, 3f, listOf(16f, 8f), backingWidthDp = 5f, backingAlpha = 0.5f, unsignalizedAlpha = 0.28f,
    )
    LaneType.Median -> LaneStyle(R.color.lane_other, 6f, listOf(18f, 10f), unsignalizedAlpha = 0.22f)
    LaneType.Striping -> LaneStyle(R.color.lane_other, 2.5f, listOf(10f, 4f, 2f, 4f), unsignalizedAlpha = 0.28f)
    LaneType.TrackedVehicle -> LaneStyle(
        R.color.lane_tracked_vehicle, 6f, backingWidthDp = 8f, backingAlpha = 0.54f, centerGapDp = 3f,
        unsignalizedAlpha = 0.4f,
    )
    LaneType.Parking -> LaneStyle(R.color.lane_parking, 3f, listOf(6f, 6f), unsignalizedAlpha = 0.25f)
    LaneType.Other -> LaneStyle(R.color.lane_other, 2.5f, listOf(4f, 8f), unsignalizedAlpha = 0.22f)
}

/** Bottom to top. */
internal fun LaneType.renderOrder(): Int = when (this) {
    LaneType.Median -> 0
    LaneType.Striping -> 1
    LaneType.Parking -> 2
    LaneType.Sidewalk -> 3
    LaneType.Bike -> 4
    LaneType.TrackedVehicle -> 5
    LaneType.Vehicle -> 6
    LaneType.Other -> 7
    LaneType.Crosswalk -> 8
}

internal fun MovementPhaseState.phaseColorResId(): Int = when (this) {
    MovementPhaseState.StopAndRemain,
    MovementPhaseState.StopThenProceed -> R.color.phase_stop
    MovementPhaseState.PreMovement,
    MovementPhaseState.PermissiveClearance,
    MovementPhaseState.ProtectedClearance,
    MovementPhaseState.CautionConflictingTraffic -> R.color.phase_caution
    MovementPhaseState.PermissiveAllowed,
    MovementPhaseState.ProtectedAllowed -> R.color.phase_allowed
    MovementPhaseState.Dark,
    MovementPhaseState.Unavailable,
    MovementPhaseState.Unknown -> R.color.phase_unknown
}

/** At rest signalised and tram connectors lead; plain MAPEM topology stays visible but recedes. */
internal fun connectorAlpha(signalized: Boolean, tram: Boolean): Float = if (signalized || tram) 0.66f else 0.40f
