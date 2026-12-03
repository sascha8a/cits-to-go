package org.opentrafficmap.citstogo.ui.intersection

import org.opentrafficmap.citstogo.ui.components.DragConfirmDirection
import org.opentrafficmap.citstogo.ui.components.DragConfirmSlider

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.opentrafficmap.citstogo.intersection.MapIntersection
import org.opentrafficmap.citstogo.intersection.directionLabel
import org.opentrafficmap.citstogo.ui.theme.CitsTheme
import org.opentrafficmap.citstogo.ui.SremRequestUiState
import org.opentrafficmap.citstogo.ui.onColor
import org.opentrafficmap.citstogo.ui.color

@Composable
internal fun SremRequestPanel(
    map: MapIntersection,
    selectedLaneIds: List<Int>,
    request: IntersectionRequestPresentation,
    onClear: () -> Unit,
    onSend: () -> Unit,
) {
    val context = LocalContext.current
    val displayState = request.state
    if (selectedLaneIds.isEmpty()) {
        Text(
            request.detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
        return
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                selectedLaneIds.joinToString(" -> ") { laneId ->
                    val direction = map.lanes.firstOrNull { it.id == laneId }?.directionLabel()
                        ?: "Direction unavailable"
                    "Lane $laneId ($direction)"
                },
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            TextButton(onClick = onClear) {
                Text("Clear")
            }
        }
        Text(
            displayState.label,
            style = MaterialTheme.typography.bodyMedium,
            color = displayState.color(context),
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            request.detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
        if (request.pair != null) {
            SremRequestSlider(
                state = displayState,
                enabled = request.canSubmit,
                onSubmit = onSend,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun SremRequestSlider(
    state: SremRequestUiState,
    enabled: Boolean,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var sliderPosition by rememberSaveable(state, enabled) {
        mutableStateOf(
            if (state in setOf(
                    SremRequestUiState.Queued,
                    SremRequestUiState.Transmitted,
                    SremRequestUiState.Acknowledged,
                    SremRequestUiState.Processing,
                    SremRequestUiState.WatchOtherTraffic,
                    SremRequestUiState.Granted,
                    SremRequestUiState.Rejected,
                    SremRequestUiState.UnknownResponse,
                    SremRequestUiState.WalkActive,
                )
            ) 1f else 0f,
        )
    }
    var submitted by rememberSaveable(state) { mutableStateOf(false) }
    val constrainedPosition = sliderPosition.coerceIn(0f, 1f)
    val stateColor = state.color(context)
    val trackColor = if (enabled) stateColor.copy(alpha = 0.22f) else MaterialTheme.colorScheme.outlineVariant
    val fillColor = if (enabled || constrainedPosition > 0f) stateColor else CitsTheme.colors.secondaryVariant

    DragConfirmSlider(
        position = constrainedPosition,
        onPositionChange = { nextPosition ->
            sliderPosition = nextPosition
            if (!submitted && nextPosition >= 0.995f) {
                submitted = true
                sliderPosition = 1f
                onSubmit()
            }
        },
        enabled = enabled,
        direction = DragConfirmDirection.RightToLeft,
        trackColor = trackColor,
        fillColor = fillColor,
        thumbRingColor = state.onColor(context),
        onDragFinished = {
            if (!submitted && state == SremRequestUiState.Ready) sliderPosition = 0f
        },
        modifier = modifier.height(96.dp),
    ) { center, radius ->
        drawSremSliderIcon(state, center, radius, state.onColor(context))
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSremSliderIcon(
    state: SremRequestUiState,
    center: Offset,
    radius: Float,
    ink: Color,
) {
    val white = ink
    val strokeWidth = 4.dp.toPx()
    when (state) {
        SremRequestUiState.WalkActive,
        SremRequestUiState.Granted -> {
            drawLine(white, center + Offset(-10.dp.toPx(), 0f), center + Offset(-2.dp.toPx(), 9.dp.toPx()), strokeWidth, cap = StrokeCap.Round)
            drawLine(white, center + Offset(-2.dp.toPx(), 9.dp.toPx()), center + Offset(13.dp.toPx(), -10.dp.toPx()), strokeWidth, cap = StrokeCap.Round)
        }
        SremRequestUiState.Failed,
        SremRequestUiState.Rejected -> {
            drawLine(white, center + Offset(-10.dp.toPx(), -10.dp.toPx()), center + Offset(10.dp.toPx(), 10.dp.toPx()), strokeWidth, cap = StrokeCap.Round)
            drawLine(white, center + Offset(10.dp.toPx(), -10.dp.toPx()), center + Offset(-10.dp.toPx(), 10.dp.toPx()), strokeWidth, cap = StrokeCap.Round)
        }
        SremRequestUiState.Queued,
        SremRequestUiState.Transmitted,
        SremRequestUiState.Acknowledged,
        SremRequestUiState.Processing,
        SremRequestUiState.WatchOtherTraffic,
        SremRequestUiState.UnknownResponse,
        SremRequestUiState.TimedOut -> {
            drawCircle(white, radius = radius * 0.34f, center = center, style = Stroke(width = strokeWidth))
            drawLine(white, center, center + Offset(0f, -12.dp.toPx()), strokeWidth, cap = StrokeCap.Round)
            drawLine(white, center, center + Offset(10.dp.toPx(), 4.dp.toPx()), strokeWidth, cap = StrokeCap.Round)
        }
        else -> {
            val arrowLength = 22.dp.toPx()
            val arrowHead = 8.dp.toPx()
            val arrowStart = Offset(center.x + arrowLength / 2f, center.y)
            val arrowEnd = Offset(center.x - arrowLength / 2f, center.y)
            drawLine(white, arrowStart, arrowEnd, strokeWidth, cap = StrokeCap.Round)
            drawLine(white, arrowEnd, Offset(arrowEnd.x + arrowHead, arrowEnd.y - arrowHead), strokeWidth, cap = StrokeCap.Round)
            drawLine(white, arrowEnd, Offset(arrowEnd.x + arrowHead, arrowEnd.y + arrowHead), strokeWidth, cap = StrokeCap.Round)
        }
    }
}
