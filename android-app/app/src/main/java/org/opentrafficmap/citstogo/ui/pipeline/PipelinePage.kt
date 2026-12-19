package org.opentrafficmap.citstogo.ui.pipeline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.util.Locale
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.data.NodeStatus
import org.opentrafficmap.citstogo.data.PipelineNodeId
import org.opentrafficmap.citstogo.data.PositionDetail
import org.opentrafficmap.citstogo.gnss.FilterKind
import org.opentrafficmap.citstogo.gnss.FixType
import org.opentrafficmap.citstogo.data.QueueGauge
import org.opentrafficmap.citstogo.ui.components.MessageTypeLegendButton
import org.opentrafficmap.citstogo.ui.components.StatusChip
import org.opentrafficmap.citstogo.ui.theme.CitsTheme

internal const val QUEUE_WARNING_FILL = 0.5f
internal const val QUEUE_CRITICAL_FILL = 0.9f

internal fun pipelineNodeTag(id: PipelineNodeId) = "pipeline_node_${id.name}"

/** Stateless Packet Flow page: the receive path top to bottom with its three sink branches, then TX. */
@Composable
internal fun PipelinePage(state: PipelineUiState, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!state.sessionActive) {
            Text(
                stringResource(R.string.pipeline_idle_hint),
                color = MaterialTheme.colorScheme.secondary,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        SectionTitle(stringResource(R.string.pipeline_section_receive))
        state.node(PipelineNodeId.Firmware)?.let { firmware ->
            NodeCard(firmware)
            FlowConnector(state.edge(PipelineNodeId.Firmware, PipelineNodeId.Source))
        }
        state.node(PipelineNodeId.Source)?.let { NodeCard(it) }
        FlowConnector(state.edge(PipelineNodeId.Source, PipelineNodeId.Graph))
        state.node(PipelineNodeId.Graph)?.let { NodeCard(it) }
        for (sink in listOf(PipelineNodeId.Observations, PipelineNodeId.Recorder, PipelineNodeId.Mqtt)) {
            val node = state.node(sink) ?: continue
            Branch {
                FlowConnector(state.edge(PipelineNodeId.Graph, sink))
                NodeCard(node)
            }
        }
        state.node(PipelineNodeId.Gnss)?.let { gnss ->
            Spacer(Modifier.height(10.dp))
            SectionTitle(stringResource(R.string.pipeline_section_position))
            NodeCard(gnss)
        }
        state.node(PipelineNodeId.Tx)?.let { tx ->
            Spacer(Modifier.height(10.dp))
            SectionTitle(stringResource(R.string.pipeline_section_transmit))
            NodeCard(tx)
            FlowConnector(state.edge(PipelineNodeId.Tx, PipelineNodeId.Source), upstream = true)
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}

/** Indents a sink under the graph with a guide line, so the fan-out reads as branches. */
@Composable
private fun Branch(content: @Composable () -> Unit) {
    val guide = MaterialTheme.colorScheme.outlineVariant
    Column(
        Modifier.fillMaxWidth().padding(start = 22.dp).drawBehind {
            val x = -12.dp.toPx()
            drawLine(guide, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
        },
    ) { content() }
}

@Composable
private fun FlowConnector(edge: PipelineEdgeUi?, upstream: Boolean = false) {
    val routed = edge != null
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, top = 2.dp, bottom = 2.dp).alpha(if (routed) 1f else 0.45f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (upstream) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward,
            contentDescription = null,
            tint = if (routed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            if (edge == null) stringResource(R.string.pipeline_edge_inactive)
            else stringResource(R.string.pipeline_edge_rate, formatRate(edge.perSecond)) + " · " + formatCount(edge.edge.frames),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary,
        )
    }
}

@Composable
private fun NodeCard(node: PipelineNodeUi) {
    val state = node.state
    var expanded by rememberSaveable(state.id) { mutableStateOf(false) }
    val title = stringResource(state.id.titleRes())
    val phaseLabel = stringResource(state.phase?.labelRes() ?: state.status.labelRes())
    val (container, ink) = statusColors(state.status)
    val description = stringResource(R.string.pipeline_cd_node, title, phaseLabel)
    val toggle = stringResource(R.string.pipeline_cd_toggle_details)
    Column(
        Modifier
            .fillMaxWidth()
            .testTag(pipelineNodeTag(state.id))
            .background(CitsTheme.colors.card, RoundedCornerShape(8.dp))
            .clickable(onClickLabel = toggle) { expanded = !expanded }
            .semantics { contentDescription = description }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(20.dp).padding(end = 4.dp),
            )
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (node.history.size > 1) {
                Sparkline(node.history, ink = container, modifier = Modifier.width(56.dp).height(20.dp).padding(end = 8.dp))
            }
            StatusChip(phaseLabel, container, ink)
        }
        state.position?.let { PositionLine(it) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Metric(stringResource(R.string.pipeline_in), node.rates.inPerSecond, state.accepted, Modifier.weight(1f))
            Metric(stringResource(R.string.pipeline_out), node.rates.outPerSecond, state.emitted, Modifier.weight(1f))
            Metric(stringResource(R.string.pipeline_dropped), node.rates.dropsPerSecond, state.dropped, Modifier.weight(1f),
                alert = state.dropped > 0)
        }
        state.queues.forEach { QueueBar(it, expanded) }
        if (expanded) {
            state.error?.let {
                Text(stringResource(R.string.pipeline_error, it), color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
            if (node.stages.isNotEmpty()) StageTable(node.stages)
            if (node.messages.isNotEmpty()) MessageTypes(node.messages)
        }
    }
}

@Composable
private fun Metric(label: String, perSecond: Double, total: Long, modifier: Modifier, alert: Boolean = false) {
    val tone = if (alert && perSecond > 0) MaterialTheme.colorScheme.error
        else if (alert) CitsTheme.colors.warning else MaterialTheme.colorScheme.onSurface
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
        Text(stringResource(R.string.pipeline_rate, formatRate(perSecond)), style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium, color = tone)
        Text(formatCount(total), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
    }
}

@Composable
private fun QueueBar(queue: QueueGauge, expanded: Boolean) {
    val color = when {
        queue.fill >= QUEUE_CRITICAL_FILL -> MaterialTheme.colorScheme.error
        queue.fill >= QUEUE_WARNING_FILL -> CitsTheme.colors.warning
        else -> CitsTheme.colors.success
    }
    Column(Modifier.fillMaxWidth().testTag("pipeline_queue_${queue.name.name}"), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(stringResource(queue.name.labelRes()), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.pipeline_queue_fill, queue.depth, queue.capacity), style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium, color = color)
        }
        val peakInk = MaterialTheme.colorScheme.onSurface
        val showPeak = queue.highWater > queue.depth
        LinearProgressIndicator(
            progress = { queue.fill },
            modifier = Modifier.fillMaxWidth().height(6.dp).drawWithContent {
                drawContent()
                if (showPeak) {
                    val x = size.width * queue.highWaterFill
                    drawLine(peakInk, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
                }
            },
            color = color,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            strokeCap = StrokeCap.Round,
            drawStopIndicator = {},
        )
        val details = buildList {
            add(stringResource(queue.policy.labelRes()))
            if (expanded || queue.highWater > queue.depth) add(stringResource(R.string.pipeline_queue_peak, queue.highWater))
            queue.oldestAgeMs?.takeIf { expanded || it > 0 }?.let { add(stringResource(R.string.pipeline_queue_wait, it.toInt())) }
        }
        Text(details.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
    }
}

@Composable
private fun PositionLine(position: PositionDetail) {
    val locale = LocalConfiguration.current.locales[0]
    val used = position.satellitesUsed
    val visible = position.satellitesVisible
    val parts = listOfNotNull(
        position.accuracy95M?.let { stringResource(R.string.pipeline_gnss_accuracy, String.format(locale, "%.1f", it)) }
            ?: stringResource(R.string.pipeline_gnss_no_fix),
        if (used != null && visible != null) stringResource(R.string.pipeline_gnss_satellites, used, visible) else null,
        if (position.dualFrequency) stringResource(R.string.pipeline_gnss_dual_frequency) else null,
        stringResource(
            when (position.filter) {
                FilterKind.Raw -> R.string.pipeline_gnss_raw
                FilterKind.ConstantVelocity -> R.string.pipeline_gnss_smoothed
                FilterKind.Ekf -> R.string.pipeline_gnss_ekf
            },
        ),
        if (position.imuActive) stringResource(R.string.pipeline_gnss_imu_active) else null,
        position.fixType?.takeIf { it != FixType.Single }?.let {
            stringResource(
                when (it) {
                    FixType.Dgnss -> R.string.pipeline_gnss_fix_dgnss
                    FixType.RtkFloat -> R.string.pipeline_gnss_fix_rtk_float
                    else -> R.string.pipeline_gnss_fix_rtk_fixed
                },
            )
        },
        if (position.recording) stringResource(R.string.pipeline_gnss_recording) else null,
        if (position.replaying) stringResource(R.string.pipeline_gnss_replaying) else null,
    )
    Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
}

@Composable
private fun StageTable(stages: List<StageUi>) {
    Column(Modifier.fillMaxWidth().testTag("pipeline_stages"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.pipeline_stages_title), style = MaterialTheme.typography.labelLarge)
        StageRow(
            stringResource(R.string.pipeline_stage_column), stringResource(R.string.pipeline_stage_rate_column),
            stringResource(R.string.pipeline_stage_avg_column), stringResource(R.string.pipeline_stage_worst_column),
            stringResource(R.string.pipeline_stage_failed_column), header = true,
        )
        stages.forEach { stage ->
            StageRow(
                stringResource(stage.id.labelRes()),
                formatRate(stage.perSecond),
                formatMicros(stage.averageMicros),
                formatMicros(stage.worstMicros),
                formatCount(stage.failed),
                failing = stage.failed > 0,
            )
        }
    }
}

@Composable
private fun StageRow(name: String, rate: String, average: String, worst: String, failed: String,
    header: Boolean = false, failing: Boolean = false) {
    val style = MaterialTheme.typography.labelMedium
    val ink = if (header) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth()) {
        Text(name, style = style, color = ink, modifier = Modifier.weight(1.6f), maxLines = 1)
        Text(rate, style = style, color = ink, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
        Text(average, style = style, color = ink, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
        Text(worst, style = style, color = ink, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
        Text(failed, style = style, modifier = Modifier.weight(0.8f), textAlign = TextAlign.End,
            color = if (failing) MaterialTheme.colorScheme.error else ink)
    }
}

@Composable
private fun MessageTypes(messages: List<MessageTypeUi>) {
    Column(Modifier.fillMaxWidth().testTag("pipeline_messages"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.pipeline_messages_title), style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f))
            MessageTypeLegendButton()
        }
        messages.forEach { message ->
            Row(Modifier.fillMaxWidth()) {
                Text(message.type?.label ?: stringResource(R.string.pipeline_message_other),
                    style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                Text(stringResource(R.string.pipeline_message_rate, formatRate(message.perSecond), formatCount(message.count)),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
            }
        }
    }
}

@Composable
private fun formatMicros(micros: Double?): String {
    val locale = LocalConfiguration.current.locales[0]
    return when {
        micros == null -> stringResource(R.string.pipeline_no_value)
        micros >= 1_000 -> stringResource(R.string.pipeline_millis, String.format(locale, "%.1f", micros / 1_000))
        else -> stringResource(R.string.pipeline_micros, String.format(locale, "%.0f", micros))
    }
}

@Composable
private fun Sparkline(values: List<Float>, ink: Color, modifier: Modifier) {
    Canvas(modifier) {
        val peak = values.max().coerceAtLeast(1f)
        val step = size.width / (values.size - 1)
        for (i in 1 until values.size) {
            drawLine(
                ink,
                Offset((i - 1) * step, size.height * (1f - values[i - 1] / peak)),
                Offset(i * step, size.height * (1f - values[i] / peak)),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun statusColors(status: NodeStatus): Pair<Color, Color> = when (status) {
    NodeStatus.Idle -> CitsTheme.colors.secondaryVariant to CitsTheme.colors.onSecondaryVariant
    NodeStatus.Starting -> CitsTheme.colors.info to CitsTheme.colors.onInfo
    NodeStatus.Running -> CitsTheme.colors.success to CitsTheme.colors.onSuccess
    NodeStatus.Degraded -> CitsTheme.colors.warning to CitsTheme.colors.onWarning
    NodeStatus.Failed -> MaterialTheme.colorScheme.error to MaterialTheme.colorScheme.onError
}

internal fun formatRate(perSecond: Double): String =
    if (perSecond >= 100) String.format(Locale.getDefault(), "%,.0f", perSecond)
    else String.format(Locale.getDefault(), "%.1f", perSecond)

internal fun formatCount(count: Long): String = String.format(Locale.getDefault(), "%,d", count)
