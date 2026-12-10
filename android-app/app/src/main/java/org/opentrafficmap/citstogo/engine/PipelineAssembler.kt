package org.opentrafficmap.citstogo.engine

import org.opentrafficmap.citstogo.data.LinkState
import org.opentrafficmap.citstogo.data.MessageCount
import org.opentrafficmap.citstogo.data.NodeStatus
import org.opentrafficmap.citstogo.data.OverflowPolicy
import org.opentrafficmap.citstogo.data.PipelineEdge
import org.opentrafficmap.citstogo.data.PipelineNodeId
import org.opentrafficmap.citstogo.data.PipelineNodeState
import org.opentrafficmap.citstogo.data.PipelineSnapshot
import org.opentrafficmap.citstogo.data.PositionDetail
import org.opentrafficmap.citstogo.data.QueueGauge
import org.opentrafficmap.citstogo.data.QueueName
import org.opentrafficmap.citstogo.data.SourceState
import org.opentrafficmap.citstogo.data.StageMetrics
import org.opentrafficmap.citstogo.data.TransmissionState
import org.opentrafficmap.citstogo.gnss.FilterKind
import org.opentrafficmap.citstogo.gnss.GnssState
import org.opentrafficmap.citstogo.protocol.FirmwareStatistics
import org.opentrafficmap.citstogo.transport.BleGattSerial

/** Everything the coordinator samples for one pipeline snapshot. Probes have already been read. */
internal data class PipelineInputs(
    val sampledAtElapsedMs: Long,
    val source: SourceState,
    val graph: GraphStats,
    val flow: GraphFlow,
    val mailbox: QueueGauge,
    val mailboxAccepted: Long,
    val mailboxDropped: Long,
    val observationsProcessed: Long,
    val observationsDiscarded: Long,
    val observationStages: List<StageMetrics> = emptyList(),
    val messages: List<MessageCount> = emptyList(),
    val firmware: FirmwareStatistics?,
    val bleQueuedNotifications: Int?,
    val recorder: PipelineNodeState?,
    val publisher: PipelineNodeState?,
    val tx: TransmissionState,
    val txQueue: QueueGauge?,
    val position: GnssState? = null,
)

/** Pure mapping from sampled node state to the fixed pipeline topology the UI renders. */
internal object PipelineAssembler {
    /** A mailbox head older than this means the coordinator thread is not keeping up. */
    const val OBSERVATION_LAG_DEGRADED_MS = 1_000L
    const val QUEUE_DEGRADED_FILL = 0.9f

    fun assemble(input: PipelineInputs): PipelineSnapshot {
        val live = input.source as? SourceState.Live
        val replay = input.source as? SourceState.Replay
        val connected = live?.link is LinkState.Connected
        val nodes = mutableListOf<PipelineNodeState>()
        val edges = mutableListOf<PipelineEdge>()

        val firmware = input.firmware?.takeIf { connected }?.let(::firmwareNode)
        if (firmware != null) {
            nodes += firmware
            edges += PipelineEdge(PipelineNodeId.Firmware, PipelineNodeId.Source, firmware.emitted)
        }

        val sourceEmitted = if (replay != null) input.graph.replayed else input.graph.received
        nodes += PipelineNodeState(
            id = PipelineNodeId.Source,
            phase = live?.link ?: replay?.phase,
            accepted = sourceEmitted,
            emitted = sourceEmitted,
            dropped = if (live != null) input.graph.gaps else 0,
            queues = listOfNotNull(input.bleQueuedNotifications?.takeIf { live != null }?.let {
                QueueGauge(QueueName.BleInput, it, BleGattSerial.INCOMING_CAPACITY, policy = OverflowPolicy.Disconnect)
            }),
        )
        val flowing = input.flow.activeSource != null
        if (flowing) edges += PipelineEdge(PipelineNodeId.Source, PipelineNodeId.Graph, sourceEmitted)

        val flow = input.flow
        nodes += PipelineNodeState(
            id = PipelineNodeId.Graph,
            status = if (flowing) NodeStatus.Running else NodeStatus.Idle,
            accepted = input.graph.received + flow.transmitted,
            emitted = flow.toObservations + flow.toRecorder + flow.toPublisher,
            dropped = flow.rejected,
        )
        if (flowing) edges += PipelineEdge(PipelineNodeId.Graph, PipelineNodeId.Observations, flow.toObservations)

        val lagging = (input.mailbox.oldestAgeMs ?: 0) > OBSERVATION_LAG_DEGRADED_MS || input.mailbox.fill >= QUEUE_DEGRADED_FILL
        nodes += PipelineNodeState(
            id = PipelineNodeId.Observations,
            status = when {
                lagging -> NodeStatus.Degraded
                flowing || input.mailbox.depth > 0 -> NodeStatus.Running
                else -> NodeStatus.Idle
            },
            accepted = input.mailboxAccepted,
            emitted = input.observationsProcessed,
            dropped = input.mailboxDropped + input.observationsDiscarded,
            queues = listOf(input.mailbox),
            stages = input.observationStages,
            messages = input.messages,
        )

        input.recorder?.let { recorder ->
            nodes += recorder.degradedWhenFull()
            if (flow.routesRecorder) edges += PipelineEdge(PipelineNodeId.Graph, PipelineNodeId.Recorder, flow.toRecorder)
        }
        input.publisher?.let { publisher ->
            nodes += publisher.degradedWhenFull()
            if (flow.routesPublisher) edges += PipelineEdge(PipelineNodeId.Graph, PipelineNodeId.Mqtt, flow.toPublisher)
        }

        input.position?.let { nodes += positionNode(it) }

        if (live != null) {
            nodes += PipelineNodeState(
                id = PipelineNodeId.Tx,
                phase = input.tx.cam,
                accepted = input.tx.requested,
                emitted = input.tx.successful,
                dropped = input.tx.failed,
                queues = listOfNotNull(input.txQueue),
            )
            if (connected) edges += PipelineEdge(PipelineNodeId.Tx, PipelineNodeId.Source, input.tx.requested - input.tx.failed)
        }
        return PipelineSnapshot(input.sampledAtElapsedMs, nodes, edges)
    }

    /** Firmware stages: Wi-Fi RX, accepted captures, then the USB/BLE output queues towards the phone. */
    fun firmwareNode(stats: FirmwareStatistics): PipelineNodeState {
        val queues = buildList {
            if (stats.usbQueueCapacity > 0) add(QueueGauge(QueueName.FirmwareUsb, stats.usbQueueDepth, stats.usbQueueCapacity,
                policy = OverflowPolicy.DropNewest))
            if (stats.bleQueueCapacity > 0) add(QueueGauge(QueueName.FirmwareBle, stats.bleQueueDepth, stats.bleQueueCapacity,
                policy = OverflowPolicy.DropNewest))
        }
        val dropped = stats.rxNoBufferTotal + stats.rxTooLargeTotal + stats.usbOutputDropsTotal + stats.bleOutputDropsTotal +
            stats.usbPartialWriteDropsTotal
        return PipelineNodeState(
            id = PipelineNodeId.Firmware,
            status = if (queues.any { it.fill >= QUEUE_DEGRADED_FILL }) NodeStatus.Degraded else NodeStatus.Running,
            accepted = stats.wifiRxPacketsTotal,
            emitted = stats.usbCapturePacketsTotal + stats.bleCapturePacketsTotal,
            dropped = dropped,
            queues = queues,
        )
    }

    private fun positionNode(gnss: GnssState) = PipelineNodeState(
        id = PipelineNodeId.Gnss,
        phase = gnss.status,
        accepted = gnss.samples,
        emitted = gnss.samples - gnss.rejected,
        dropped = gnss.rejected,
        position = PositionDetail(
            accuracy95M = gnss.estimate?.horizontal95M,
            satellitesUsed = gnss.satellites?.used,
            satellitesVisible = gnss.satellites?.visible,
            dualFrequency = gnss.satellites?.dualFrequency == true,
            filter = gnss.filter,
            imuActive = gnss.debug?.diagnostics?.imuActive ?: (gnss.filter == FilterKind.Ekf && gnss.estimate?.yawRateDegPerS != null),
            fixType = gnss.estimate?.fixType,
            recording = gnss.recording != null,
            replaying = gnss.replaying,
        ),
    )

    private fun PipelineNodeState.degradedWhenFull(): PipelineNodeState =
        if (status == NodeStatus.Running && queues.any { it.fill >= QUEUE_DEGRADED_FILL }) copy(status = NodeStatus.Degraded) else this
}
