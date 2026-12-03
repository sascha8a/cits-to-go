package org.opentrafficmap.citstogo.ui.intersection

import android.graphics.Paint as AndroidPaint
import android.graphics.Typeface as AndroidTypeface
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import kotlin.math.hypot
import kotlin.math.sqrt
import org.opentrafficmap.citstogo.intersection.CountdownLabelBounds
import org.opentrafficmap.citstogo.intersection.LaneConnection
import org.opentrafficmap.citstogo.intersection.LaneType
import org.opentrafficmap.citstogo.intersection.MapIntersection
import org.opentrafficmap.citstogo.intersection.MapLane
import org.opentrafficmap.citstogo.intersection.MovementPhaseState
import org.opentrafficmap.citstogo.intersection.SpatIntersection
import org.opentrafficmap.citstogo.intersection.countdownLaneRepresentatives
import org.opentrafficmap.citstogo.intersection.countdownSignalGroupsForSelection
import org.opentrafficmap.citstogo.intersection.countdownSideOffset
import org.opentrafficmap.citstogo.intersection.intersectionConnectionVisible
import org.opentrafficmap.citstogo.intersection.intersectionLaneSelectionAlpha
import org.opentrafficmap.citstogo.intersection.placeCountdownLabel
import org.opentrafficmap.citstogo.intersection.secondsUntilChange
import org.opentrafficmap.citstogo.intersection.selectableLaneIds

import androidx.compose.ui.graphics.drawscope.DrawScope
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.ui.DevicePosition
import org.opentrafficmap.citstogo.ui.color

private const val LANE_TIMING_ZOOM_THRESHOLD = 2.2f

internal fun DrawScope.drawIntersection(
    map: MapIntersection,
    geometry: IntersectionGeometry,
    spat: SpatIntersection?,
    currentPosition: DevicePosition?,
    selectedCrosswalkLaneIds: List<Int>,
    selectableFirstLaneIds: Set<Int>,
    selectableSecondLaneIds: Set<Int>,
    activeConnectionPairs: Set<Pair<Int, Int>>,
    zoomScale: Float,
    panOffset: Offset,
    nowMs: Long,
    canvasBackground: Color,
    paletteColor: (Int) -> Color,
) {
    val signalGroups = spat?.movementsBySignalGroup.orEmpty()
    fun phaseColor(state: MovementPhaseState) = paletteColor(state.phaseColorResId())
    fun baseColor(type: LaneType) = paletteColor(type.baseColorResId())
    val projection = geometry.project(size.width, size.height, zoomScale, panOffset, IntersectionPadding.toPx()) ?: return
    val (minX, maxX, minY, maxY) = projection.bounds

    fun drawLocationDot(center: Offset, accuracyM: Float?) {
        accuracyM?.let { accuracy ->
            val accuracyRadius = (accuracy * 100f * projection.pixelsPerCm)
                .coerceIn(10.dp.toPx(), 48.dp.toPx())
            drawCircle(
                color = paletteColor(R.color.info).copy(alpha = 0.08f),
                radius = accuracyRadius,
                center = center,
            )
            drawCircle(
                color = paletteColor(R.color.info).copy(alpha = 0.24f),
                radius = accuracyRadius,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
        }
        drawCircle(paletteColor(R.color.on_info), radius = 8.dp.toPx(), center = center)
        drawCircle(paletteColor(R.color.info), radius = 6.dp.toPx(), center = center)
        drawCircle(paletteColor(R.color.on_info), radius = 2.dp.toPx(), center = center)
    }

    fun drawLocationEdgeArrow(direction: Offset) {
        val margin = 16.dp.toPx()
        val halfWidth = (size.width / 2f - margin).coerceAtLeast(1f)
        val halfHeight = (size.height / 2f - margin).coerceAtLeast(1f)
        val vectorLength = sqrt(direction.x * direction.x + direction.y * direction.y).coerceAtLeast(0.001f)
        val unit = Offset(direction.x / vectorLength, direction.y / vectorLength)
        val edgeScale = minOf(
            halfWidth / kotlin.math.abs(unit.x).coerceAtLeast(0.001f),
            halfHeight / kotlin.math.abs(unit.y).coerceAtLeast(0.001f),
        )
        val tip = Offset(size.width / 2f, size.height / 2f) + unit * edgeScale
        val markerLength = 22.dp.toPx()
        val markerHalfWidth = 9.dp.toPx()
        val base = tip - unit * markerLength
        val normal = Offset(-unit.y, unit.x)
        val arrow = Path().apply {
            moveTo(tip.x, tip.y)
            lineTo(base.x + normal.x * markerHalfWidth, base.y + normal.y * markerHalfWidth)
            lineTo(base.x - normal.x * markerHalfWidth, base.y - normal.y * markerHalfWidth)
            close()
        }
        drawCircle(paletteColor(R.color.on_info).copy(alpha = 0.92f), radius = 17.dp.toPx(), center = tip - unit * 9.dp.toPx())
        drawPath(arrow, paletteColor(R.color.on_info), style = Stroke(width = 5.dp.toPx(), join = StrokeJoin.Round))
        drawPath(arrow, paletteColor(R.color.info))
    }

    fun connectionColorFor(lane: MapLane, connection: LaneConnection): Color {
        val phase = connection.signalGroup?.let { signalGroups[it]?.currentEvent?.state }
        return phase?.let { phaseColor(it) } ?: baseColor(lane.laneType)
    }

    fun laneSelectionAlpha(lane: MapLane): Float {
        // While a selection is active keep vehicle-type-compatible lanes at full emphasis and dim the
        // rest; before any selection every lane is shown normally so the full layout stays readable.
        return intersectionLaneSelectionAlpha(
            laneId = lane.id,
            selectedLaneIds = selectedCrosswalkLaneIds,
            selectableLaneIds = selectableSecondLaneIds + selectableFirstLaneIds,
        )
    }

    fun laneLabelPoint(
        lane: MapLane,
        labelWidth: Float,
        labelHeight: Float,
        laneWidth: Float,
    ): Offset {
        val lanePoints = lane.nodes.map(projection::point)
        val startPoint = lanePoints.first()
        val endPoint = lanePoints.last()
        val center = Offset((startPoint.x + endPoint.x) / 2f, (startPoint.y + endPoint.y) / 2f)
        if (lane.laneType != LaneType.Crosswalk) return center

        val laneLength = lanePoints.zipWithNext().sumOf { (start, end) ->
            hypot((end.x - start.x).toDouble(), (end.y - start.y).toDouble())
        }.toFloat()
        val sideOffset = countdownSideOffset(
            directionX = endPoint.x - startPoint.x,
            directionY = endPoint.y - startPoint.y,
            laneLength = laneLength,
            labelWidth = labelWidth,
            labelHeight = labelHeight,
            laneWidth = laneWidth,
            gap = 5.dp.toPx(),
        )
        if (sideOffset.first == 0f && sideOffset.second == 0f) return center

        val firstSide = center + Offset(sideOffset.first, sideOffset.second)
        val secondSide = center - Offset(sideOffset.first, sideOffset.second)
        fun viewportOverflow(labelCenter: Offset): Float {
            val left = labelCenter.x - labelWidth / 2f
            val right = labelCenter.x + labelWidth / 2f
            val top = labelCenter.y - labelHeight / 2f
            val bottom = labelCenter.y + labelHeight / 2f
            return (-left).coerceAtLeast(0f) +
                (right - size.width).coerceAtLeast(0f) +
                (-top).coerceAtLeast(0f) +
                (bottom - size.height).coerceAtLeast(0f)
        }
        return if (viewportOverflow(firstSide) <= viewportOverflow(secondSide)) firstSide else secondSide
    }

    // Builds a lane's polyline by projecting each decoded node into screen space. Node coordinates
    // are in lane-centimetre space; the `point(...)` transform maps them into the current viewport.
    fun lanePath(lane: MapLane): Path = Path().apply {
        val first = projection.point(lane.nodes.first())
        moveTo(first.x, first.y)
        lane.nodes.drop(1).forEach { node ->
            val p = projection.point(node)
            lineTo(p.x, p.y)
        }
    }

    val crosswalkDash = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 8.dp.toPx()))
    val bikeDash = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 7.dp.toPx()))
    val sidewalkDash = PathEffect.dashPathEffect(floatArrayOf(16.dp.toPx(), 8.dp.toPx()))
    val medianDash = PathEffect.dashPathEffect(floatArrayOf(18.dp.toPx(), 10.dp.toPx()))
    val stripingDash = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 4.dp.toPx(), 2.dp.toPx(), 4.dp.toPx()))
    val parkingDash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx()))
    val otherDash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 8.dp.toPx()))

    class LaneVisualStyle(
        val width: Float,
        val pathEffect: PathEffect? = null,
        val backingWidth: Float? = null,
        val backingColor: Color = paletteColor(R.color.lane_backing).copy(alpha = 0.84f),
        val centerGapWidth: Float? = null,
        val unsignalizedAlpha: Float = 0.72f,
    )

    fun styleFor(type: LaneType): LaneVisualStyle = when (type) {
        LaneType.Vehicle -> LaneVisualStyle(width = 4.5.dp.toPx(), unsignalizedAlpha = 0.58f)
        LaneType.Crosswalk -> LaneVisualStyle(
            width = 5.dp.toPx(),
            pathEffect = crosswalkDash,
            backingWidth = 8.dp.toPx(),
            backingColor = paletteColor(R.color.lane_backing).copy(alpha = 0.76f),
            unsignalizedAlpha = 0.76f,
        )
        LaneType.Bike -> LaneVisualStyle(
            width = 3.5.dp.toPx(),
            pathEffect = bikeDash,
            backingWidth = 5.5.dp.toPx(),
            backingColor = paletteColor(R.color.lane_backing).copy(alpha = 0.58f),
            unsignalizedAlpha = 0.42f,
        )
        LaneType.Sidewalk -> LaneVisualStyle(
            width = 3.dp.toPx(),
            pathEffect = sidewalkDash,
            backingWidth = 5.dp.toPx(),
            backingColor = paletteColor(R.color.lane_backing).copy(alpha = 0.5f),
            unsignalizedAlpha = 0.28f,
        )
        LaneType.Median -> LaneVisualStyle(
            width = 6.dp.toPx(),
            pathEffect = medianDash,
            unsignalizedAlpha = 0.22f,
        )
        LaneType.Striping -> LaneVisualStyle(
            width = 2.5.dp.toPx(),
            pathEffect = stripingDash,
            unsignalizedAlpha = 0.28f,
        )
        LaneType.TrackedVehicle -> LaneVisualStyle(
            width = 6.dp.toPx(),
            backingWidth = 8.dp.toPx(),
            backingColor = paletteColor(R.color.lane_backing).copy(alpha = 0.54f),
            centerGapWidth = 3.dp.toPx(),
            unsignalizedAlpha = 0.4f,
        )
        LaneType.Parking -> LaneVisualStyle(
            width = 3.dp.toPx(),
            pathEffect = parkingDash,
            unsignalizedAlpha = 0.25f,
        )
        LaneType.Other -> LaneVisualStyle(
            width = 2.5.dp.toPx(),
            pathEffect = otherDash,
            unsignalizedAlpha = 0.22f,
        )
    }

    fun drawCenterGap(path: Path, style: LaneVisualStyle) {
        style.centerGapWidth?.let { centerGapWidth ->
            drawPath(
                path = path,
                color = canvasBackground,
                style = Stroke(
                    width = centerGapWidth,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                    pathEffect = style.pathEffect,
                ),
            )
        }
    }

    fun drawStyledPath(
        path: Path,
        style: LaneVisualStyle,
        color: Color,
        colorAlpha: Float,
        styleAlpha: Float,
    ) {
        style.backingWidth?.let { backingWidth ->
            drawPath(
                path = path,
                color = style.backingColor.copy(alpha = style.backingColor.alpha * styleAlpha),
                style = Stroke(
                    width = backingWidth,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                    pathEffect = style.pathEffect,
                ),
            )
        }
        drawPath(
            path = path,
            color = color.copy(alpha = colorAlpha),
            style = Stroke(
                width = style.width,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
                pathEffect = style.pathEffect,
            ),
        )
        drawCenterGap(path, style)
    }

    fun renderOrder(type: LaneType): Int = when (type) {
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

    map.lanes.sortedBy { renderOrder(it.laneType) }.forEach { lane ->
        if (lane.nodes.size < 2) return@forEach
        val color = baseColor(lane.laneType)
        val path = lanePath(lane)
        val style = styleFor(lane.laneType)
        val selectionAlpha = laneSelectionAlpha(lane)
        drawStyledPath(
            path = path,
            style = style,
            color = color,
            colorAlpha = style.unsignalizedAlpha * selectionAlpha,
            styleAlpha = selectionAlpha,
        )
        if (lane.id in selectedCrosswalkLaneIds) {
            drawPath(
                path = path,
                color = paletteColor(R.color.primary),
                style = Stroke(
                    width = style.width + 7.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
            drawPath(
                path = path,
                color = paletteColor(R.color.on_primary),
                style = Stroke(
                    width = style.width + 3.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
            drawPath(
                path = path,
                color = color,
                style = Stroke(
                    width = style.width,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                    pathEffect = style.pathEffect,
                ),
            )
            drawCenterGap(path, style)
        }
    }
    geometry.connectors.forEach { connector ->
        val lane = connector.lane
        val connectedLane = connector.target
        val connection = connector.connection
        val style = styleFor(lane.laneType)
        val connectionIsVisible = intersectionConnectionVisible(
            laneId = lane.id,
            connectedLaneId = connectedLane.id,
            selectedLaneIds = selectedCrosswalkLaneIds,
        )
        if (!connectionIsVisible) return@forEach
        val (start, control1, control2, end) = connector.project(projection, IntersectionConnectorControlDistance.toPx() * zoomScale)
        val path = Path().apply {
            moveTo(start.x, start.y)
            cubicTo(
                control1.x,
                control1.y,
                control2.x,
                control2.y,
                end.x,
                end.y,
            )
        }
        val signalized = connection.signalGroup?.let(signalGroups::containsKey) == true
        val tram = lane.laneType == LaneType.TrackedVehicle || connectedLane.laneType == LaneType.TrackedVehicle
        // Selected movement connections stand out; at rest signalized/tram connectors lead and
        // plain MAPEM topology connectors stay visible but recede, so nothing looks disconnected.
        val connectionAlpha = when {
            selectedCrosswalkLaneIds.isNotEmpty() -> 0.92f
            signalized || tram -> 0.66f
            else -> 0.40f
        }
        // Emphasize connections that are currently tappable targets (leaving the selected inbound
        // lane and compatible with the vehicle type) so the lane -> connection path is discoverable.
        val isActiveTapTarget = connector.lanePair in activeConnectionPairs
        if (isActiveTapTarget) {
            drawPath(
                path = path,
                color = paletteColor(R.color.primary).copy(alpha = 0.5f),
                style = Stroke(
                    width = style.width + 9.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
        drawStyledPath(
            path = path,
            style = style,
            color = connectionColorFor(lane, connection),
            colorAlpha = connectionAlpha,
            styleAlpha = connectionAlpha,
        )
    }
    if (zoomScale >= LANE_TIMING_ZOOM_THRESHOLD || selectedCrosswalkLaneIds.isNotEmpty()) {
        val textPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = paletteColor(R.color.on_phase_active).toArgb()
            textAlign = AndroidPaint.Align.LEFT
            textSize = 12.dp.toPx()
            typeface = AndroidTypeface.create(AndroidTypeface.DEFAULT, AndroidTypeface.BOLD)
        }
        val horizontalPadding = 6.dp.toPx()
        val verticalPadding = 3.dp.toPx()
        val occupiedLabels = mutableListOf<CountdownLabelBounds>()
        val representatives = countdownLaneRepresentatives(
            lanes = map.lanes,
            availableSignalGroups = signalGroups.keys,
            selectedLaneIds = selectedCrosswalkLaneIds.toSet(),
            selectableLaneIds = selectableSecondLaneIds,
        )
        val emphasizedSignalGroups = countdownSignalGroupsForSelection(
            lanes = map.lanes,
            selectedLaneIds = selectedCrosswalkLaneIds,
            availableSignalGroups = signalGroups.keys,
        )
        representatives.forEach { representative ->
            val lane = representative.lane
            if (lane.nodes.size < 2) return@forEach
            if (zoomScale < LANE_TIMING_ZOOM_THRESHOLD &&
                lane.id !in selectedCrosswalkLaneIds && lane.id !in selectableSecondLaneIds
            ) return@forEach
            val event = signalGroups[representative.signalGroup]?.currentEvent ?: return@forEach
            val seconds = event.secondsUntilChange(spat, nowMs) ?: return@forEach
            val label = "${seconds}s"
            val textWidth = textPaint.measureText(label)
            val labelWidth = textWidth + horizontalPadding * 2
            val labelHeight = textPaint.textSize + verticalPadding * 2
            val labelPoint = laneLabelPoint(
                lane = lane,
                labelWidth = labelWidth,
                labelHeight = labelHeight,
                laneWidth = styleFor(lane.laneType).width,
            )
            val bounds = placeCountdownLabel(
                preferredX = labelPoint.x,
                preferredY = labelPoint.y,
                labelWidth = labelWidth,
                labelHeight = labelHeight,
                viewportWidth = size.width,
                viewportHeight = size.height,
                occupied = occupiedLabels,
                gap = 4.dp.toPx(),
            ) ?: return@forEach
            occupiedLabels += bounds
            val topLeft = Offset(bounds.left, bounds.top)
            val deemphasized = emphasizedSignalGroups.isNotEmpty() &&
                representative.signalGroup !in emphasizedSignalGroups
            drawRoundRect(
                color = phaseColor(event.state).copy(alpha = if (deemphasized) 0.16f else 0.94f),
                topLeft = topLeft,
                size = Size(labelWidth, labelHeight),
                cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx()),
            )
            textPaint.color = (if (deemphasized) paletteColor(R.color.on_surface_variant) else paletteColor(R.color.on_phase_active)).toArgb()
            drawContext.canvas.nativeCanvas.drawText(
                label,
                topLeft.x + horizontalPadding,
                topLeft.y + verticalPadding + textPaint.textSize * 0.82f,
                textPaint,
            )
        }
    }

    currentPosition?.let { position ->
        val location = position.toIntersectionOffsetCm(map)
        val laneWidthPadding = ((map.laneWidthCm ?: 300) / 2f).coerceAtLeast(150f)
        val withinIntersection =
            location.x in (minX - laneWidthPadding)..(maxX + laneWidthPadding) &&
                location.y in (minY - laneWidthPadding)..(maxY + laneWidthPadding)
        if (withinIntersection) {
            drawLocationDot(projection.point(location.x, location.y), position.accuracyM)
        } else {
            val centerX = (minX + maxX) / 2f
            val centerY = (minY + maxY) / 2f
            drawLocationEdgeArrow(
                Offset(
                    x = location.x - centerX,
                    y = centerY - location.y,
                ),
            )
        }
    }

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

private fun LaneType.baseColorResId(): Int = when (this) {
    LaneType.Vehicle -> R.color.lane_vehicle
    LaneType.Crosswalk -> R.color.lane_crosswalk
    LaneType.Bike -> R.color.lane_bike
    LaneType.Sidewalk -> R.color.lane_sidewalk
    LaneType.TrackedVehicle -> R.color.lane_tracked_vehicle
    LaneType.Parking -> R.color.lane_parking
    LaneType.Median,
    LaneType.Striping,
    LaneType.Other -> R.color.lane_other
}
