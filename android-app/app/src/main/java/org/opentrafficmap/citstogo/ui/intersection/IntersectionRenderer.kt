package org.opentrafficmap.citstogo.ui.intersection

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.exp
import kotlin.math.hypot
import org.opentrafficmap.citstogo.intersection.MapIntersection
import org.opentrafficmap.citstogo.intersection.SpatIntersection
import org.opentrafficmap.citstogo.intersection.connectedSremLaneIds
import org.opentrafficmap.citstogo.intersection.incidentConnectionMovements
import org.opentrafficmap.citstogo.intersection.selectableLaneIds
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.ui.DevicePosition

private const val INTERSECTION_MAX_ZOOM = 6f
private const val DOUBLE_TAP_TIMEOUT_MS = 300L
private const val TAP_TIMEOUT_MS = 220L
private const val QUICK_SCALE_SENSITIVITY = 0.006f
internal val IntersectionPadding = 28.dp
internal val IntersectionConnectorControlDistance = 96.dp

@Composable
internal fun IntersectionRenderer(
    map: MapIntersection,
    spat: SpatIntersection?,
    currentPosition: DevicePosition?,
    sremProfile: SremProfile,
    selectedCrosswalkLaneIds: List<Int>,
    onSelectionChange: (List<Int>) -> Unit,
    modifier: Modifier = Modifier,
    clock: androidx.compose.runtime.State<Long> = rememberIntersectionClock(),
) {
    val geometry = remember(map.key, map.revision, map.lanes) { IntersectionGeometry(map) }
    val context = LocalContext.current
    fun paletteColor(resId: Int) = Color(ContextCompat.getColor(context, resId))
    val canvasBackground = paletteColor(R.color.surface)
    var zoomScale by rememberSaveable(map.key.toString(), map.revision) { mutableStateOf(1f) }
    var panX by rememberSaveable(map.key.toString(), map.revision) { mutableStateOf(0f) }
    var panY by rememberSaveable(map.key.toString(), map.revision) { mutableStateOf(0f) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var lastTapUpMs by remember { mutableStateOf<Long?>(null) }
    var lastTapPosition by remember { mutableStateOf<Offset?>(null) }
    val firstSelectedLaneId = selectedCrosswalkLaneIds.firstOrNull()
    val selectableSecondLaneIds = remember(map, firstSelectedLaneId, sremProfile) {
        firstSelectedLaneId?.let { connectedSremLaneIds(map, it, sremProfile) }.orEmpty()
    }
    val selectableFirstLaneIds = remember(map, sremProfile) { selectableLaneIds(map, sremProfile) }
    val currentSelectedLaneIds by rememberUpdatedState(selectedCrosswalkLaneIds)
    val currentProfile by rememberUpdatedState(sremProfile)
    val currentGeometry by rememberUpdatedState(geometry)
    val select by rememberUpdatedState(onSelectionChange)
    // Connections incident to the selected lane that are tappable for this vehicle type (either direction).
    val activeConnectionPairs = remember(map, selectedCrosswalkLaneIds, sremProfile) {
        selectedCrosswalkLaneIds.singleOrNull()?.let { laneId ->
            incidentConnectionMovements(map, sremProfile, laneId)
                .mapTo(mutableSetOf()) { lanePairKey(it.inboundLaneId, it.outboundLaneId) }
        }.orEmpty()
    }
    fun updateTransform(nextScale: Float, nextPan: Offset) {
        val constrainedScale = nextScale.coerceIn(1f, INTERSECTION_MAX_ZOOM)
        val constrainedPan = clampIntersectionPan(
            pan = nextPan,
            zoom = constrainedScale,
            width = canvasSize.width.toFloat(),
            height = canvasSize.height.toFloat(),
        )
        zoomScale = constrainedScale
        panX = constrainedPan.x
        panY = constrainedPan.y
    }
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(420.dp)
            .onSizeChanged { canvasSize = it }
            .clip(RoundedCornerShape(8.dp))
            .background(canvasBackground)
            .pointerInput(map.key, map.revision) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    down.consume()
                    val downPosition = down.position
                    val downTimeMs = down.uptimeMillis
                    val tapSlop = 18.dp.toPx()
                    val doubleTapSlop = 56.dp.toPx()
                    val isQuickScale = lastTapUpMs
                        ?.let { downTimeMs - it <= DOUBLE_TAP_TIMEOUT_MS }
                        ?.takeIf { it }
                        ?.let {
                            lastTapPosition?.let { previousTap ->
                                hypot(
                                    (downPosition.x - previousTap.x).toDouble(),
                                    (downPosition.y - previousTap.y).toDouble(),
                                ) <= doubleTapSlop
                            }
                        } == true
                    if (isQuickScale) {
                        lastTapUpMs = null
                        lastTapPosition = null
                    }
                    var movedDistance = 0f
                    var lastQuickScaleY = downPosition.y
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressedChanges = event.changes.filter { it.pressed }
                        event.changes.forEach { it.consume() }
                        if (pressedChanges.isEmpty()) {
                            if (!isQuickScale && movedDistance <= tapSlop && event.changes.any { !it.pressed }) {
                                val upTimeMs = event.changes.maxOf { it.uptimeMillis }
                                if (upTimeMs - downTimeMs <= TAP_TIMEOUT_MS) {
                                    val geometryAtTap = currentGeometry
                                    geometryAtTap.project(
                                        canvasSize.width.toFloat(), canvasSize.height.toFloat(), zoomScale,
                                        Offset(panX, panY), IntersectionPadding.toPx(),
                                    )?.let { projection ->
                                        geometryAtTap.selectAt(
                                            profile = currentProfile,
                                            selectedLaneIds = currentSelectedLaneIds,
                                            projection = projection,
                                            tap = downPosition,
                                            laneSlopPx = tapSlop,
                                            connectionSlopPx = 24.dp.toPx(),
                                            controlDistancePx = IntersectionConnectorControlDistance.toPx() * zoomScale,
                                        )?.let(select)
                                    }
                                    lastTapUpMs = upTimeMs
                                    lastTapPosition = downPosition
                                }
                            }
                            break
                        }

                        if (isQuickScale && pressedChanges.size == 1) {
                            val currentY = pressedChanges.first().position.y
                            val dy = currentY - lastQuickScaleY
                            val scaleChange = exp((dy * QUICK_SCALE_SENSITIVITY).toDouble()).toFloat()
                            val nextScale = (zoomScale * scaleChange).coerceIn(1f, INTERSECTION_MAX_ZOOM)
                            val actualScaleChange = nextScale / zoomScale
                            updateTransform(
                                nextScale = nextScale,
                                nextPan = downPosition - (downPosition - Offset(panX, panY)) * actualScaleChange,
                            )
                            movedDistance += kotlin.math.abs(dy)
                            lastQuickScaleY = currentY
                            continue
                        }

                        if (pressedChanges.size >= 2) {
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            val centroid = event.calculateCentroid()
                            val nextScale = (zoomScale * zoom).coerceIn(1f, INTERSECTION_MAX_ZOOM)
                            val scaleChange = nextScale / zoomScale
                            val currentPan = Offset(panX, panY)
                            updateTransform(
                                nextScale = nextScale,
                                nextPan = centroid - (centroid - currentPan) * scaleChange + pan,
                            )
                            movedDistance += hypot(pan.x.toDouble(), pan.y.toDouble()).toFloat()
                            continue
                        }

                        val change = pressedChanges.first()
                        val pan = change.position - change.previousPosition
                        updateTransform(
                            nextScale = zoomScale,
                            nextPan = Offset(panX + pan.x, panY + pan.y),
                        )
                        movedDistance += hypot(pan.x.toDouble(), pan.y.toDouble()).toFloat()
                    }
                }
            },
    ) {
        drawIntersection(
            map = map,
            geometry = geometry,
            spat = spat,
            currentPosition = currentPosition,
            selectedCrosswalkLaneIds = selectedCrosswalkLaneIds,
            selectableFirstLaneIds = selectableFirstLaneIds,
            selectableSecondLaneIds = selectableSecondLaneIds,
            activeConnectionPairs = activeConnectionPairs,
            zoomScale = zoomScale,
            panOffset = Offset(panX, panY),
            nowMs = clock.value,
            canvasBackground = canvasBackground,
            paletteColor = ::paletteColor,
        )
    }
}
