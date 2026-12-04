package org.opentrafficmap.citstogo.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentrafficmap.citstogo.data.BrokerPhase
import org.opentrafficmap.citstogo.data.CaptureIntent
import org.opentrafficmap.citstogo.data.LinkState
import org.opentrafficmap.citstogo.data.MessageCount
import org.opentrafficmap.citstogo.data.StageId
import org.opentrafficmap.citstogo.data.StageMetrics
import org.opentrafficmap.citstogo.protocol.ItsPacketType
import org.opentrafficmap.citstogo.data.NodeStatus
import org.opentrafficmap.citstogo.data.OverflowPolicy
import org.opentrafficmap.citstogo.data.PipelineNodeId
import org.opentrafficmap.citstogo.data.PipelineNodeState
import org.opentrafficmap.citstogo.data.QueueGauge
import org.opentrafficmap.citstogo.data.QueueName
import org.opentrafficmap.citstogo.data.ReplayPhase
import org.opentrafficmap.citstogo.data.SourceState
import org.opentrafficmap.citstogo.data.TransmissionState
import org.opentrafficmap.citstogo.data.WriterPhase
import org.opentrafficmap.citstogo.protocol.FirmwareStatistics
import org.opentrafficmap.citstogo.transport.ConnectionMode
import org.opentrafficmap.citstogo.transport.LinkFailure

class PipelineAssemblerTest {
    private val connected = SourceState.Live(CaptureIntent(ConnectionMode.USB, automatic = false), LinkState.Connected(1, "USB"))
    private val mailbox = QueueGauge(QueueName.Mailbox, 0, 4096, policy = OverflowPolicy.DropOldest)

    private fun inputs(
        source: SourceState = connected,
        flow: GraphFlow = GraphFlow(toObservations = 10, toRecorder = 10, toPublisher = 10, activeSource = FrameSource.USB,
            routesRecorder = true, routesPublisher = true),
        mailbox: QueueGauge = this.mailbox,
        firmware: FirmwareStatistics? = null,
        recorder: PipelineNodeState? = PipelineNodeState(PipelineNodeId.Recorder, WriterPhase.Recording, accepted = 10, emitted = 10),
        publisher: PipelineNodeState? = PipelineNodeState(PipelineNodeId.Mqtt, BrokerPhase.Connected, accepted = 10, emitted = 7),
    ) = PipelineInputs(
        sampledAtElapsedMs = 1_000, source = source, graph = GraphStats(received = 10, gaps = 2, replayed = 4), flow = flow,
        mailbox = mailbox, mailboxAccepted = 10, mailboxDropped = 0, observationsProcessed = 9, observationsDiscarded = 1,
        firmware = firmware, bleQueuedNotifications = null, recorder = recorder, publisher = publisher,
        tx = TransmissionState(requested = 3, successful = 2, failed = 1), txQueue = null,
        observationStages = listOf(StageMetrics(StageId.Decoder, processed = 9)),
        messages = listOf(MessageCount(ItsPacketType.CAM, 9)),
    )

    @Test fun liveCaptureHasFullTopology() {
        val snapshot = PipelineAssembler.assemble(inputs())
        assertEquals(
            listOf(PipelineNodeId.Source, PipelineNodeId.Graph, PipelineNodeId.Observations, PipelineNodeId.Recorder,
                PipelineNodeId.Mqtt, PipelineNodeId.Tx),
            snapshot.nodes.map { it.id },
        )
        assertEquals(10L, snapshot.edge(PipelineNodeId.Source, PipelineNodeId.Graph)?.frames)
        assertEquals(10L, snapshot.edge(PipelineNodeId.Graph, PipelineNodeId.Recorder)?.frames)
        assertEquals(2L, snapshot.edge(PipelineNodeId.Tx, PipelineNodeId.Source)?.frames)
        val source = snapshot.node(PipelineNodeId.Source)!!
        assertEquals(NodeStatus.Running, source.status)
        assertEquals(2L, source.dropped)
        val observations = snapshot.node(PipelineNodeId.Observations)!!
        assertEquals(9L, observations.emitted)
        assertEquals(1L, observations.dropped)
        assertEquals(listOf(StageId.Decoder), observations.stages.map { it.id })
        assertEquals(listOf(MessageCount(ItsPacketType.CAM, 9)), observations.messages)
    }

    @Test fun replayWithoutRecordOrPublishOmitsSinkEdges() {
        val snapshot = PipelineAssembler.assemble(inputs(
            source = SourceState.Replay(2, ReplayPhase.Playing),
            flow = GraphFlow(toObservations = 4, activeSource = FrameSource.PCAP),
        ))
        assertNull(snapshot.edge(PipelineNodeId.Graph, PipelineNodeId.Recorder))
        assertNull(snapshot.edge(PipelineNodeId.Graph, PipelineNodeId.Mqtt))
        assertNotNull(snapshot.edge(PipelineNodeId.Graph, PipelineNodeId.Observations))
        assertEquals(4L, snapshot.node(PipelineNodeId.Source)?.emitted)
        assertNull(snapshot.node(PipelineNodeId.Tx))
    }

    @Test fun idleHasNoEdges() {
        val snapshot = PipelineAssembler.assemble(inputs(source = SourceState.Idle, flow = GraphFlow(), recorder = null))
        assertTrue(snapshot.edges.isEmpty())
        assertEquals(NodeStatus.Idle, snapshot.node(PipelineNodeId.Source)?.status)
        assertEquals(NodeStatus.Idle, snapshot.node(PipelineNodeId.Graph)?.status)
        assertNull(snapshot.node(PipelineNodeId.Recorder))
    }

    @Test fun laggingMailboxDegradesObservations() {
        val snapshot = PipelineAssembler.assemble(inputs(mailbox = mailbox.copy(depth = 10, oldestAgeMs = 5_000)))
        assertEquals(NodeStatus.Degraded, snapshot.node(PipelineNodeId.Observations)?.status)
    }

    @Test fun nearlyFullSinkQueueDegradesRunningSink() {
        val full = QueueGauge(QueueName.RecorderChannel, 1000, 1024, policy = OverflowPolicy.DropNewest)
        val snapshot = PipelineAssembler.assemble(inputs(
            recorder = PipelineNodeState(PipelineNodeId.Recorder, WriterPhase.Recording, queues = listOf(full))))
        assertEquals(NodeStatus.Degraded, snapshot.node(PipelineNodeId.Recorder)?.status)
    }

    @Test fun firmwareShownOnlyWhileConnected() {
        val stats = firmwareStatistics()
        val live = PipelineAssembler.assemble(inputs(firmware = stats))
        val firmware = live.node(PipelineNodeId.Firmware)!!
        assertEquals(100L, firmware.accepted)
        assertEquals(90L, firmware.emitted)
        assertEquals(6L, firmware.dropped)
        assertEquals(listOf(QueueName.FirmwareUsb), firmware.queues.map { it.name })
        assertEquals(90L, live.edge(PipelineNodeId.Firmware, PipelineNodeId.Source)?.frames)

        val retrying = SourceState.Live(CaptureIntent(ConnectionMode.USB, false), LinkState.Retry(LinkFailure.IoError, "gone", 0))
        assertNull(PipelineAssembler.assemble(inputs(source = retrying, firmware = stats)).node(PipelineNodeId.Firmware))
    }

    private fun firmwareStatistics() = FirmwareStatistics(
        uptimeMs = 0, sampleMs = 1000, wifiRxPacketsPerSecond = 0, capturedPacketsPerSecond = 0,
        usbCapturePacketsPerSecond = 0, bleCapturePacketsPerSecond = 0, usbBytesPerSecond = 0, bleBytesPerSecond = 0,
        bleNotificationsPerSecond = 0, rxNoBufferTotal = 1, rxTooLargeTotal = 2, bleInputDropsTotal = 50,
        usbOutputDropsTotal = 3, bleOutputDropsTotal = 0, usbPartialWriteDropsTotal = 0, bleNotifyFailuresTotal = 0,
        wifiRxPacketsTotal = 100, capturedPacketsTotal = 95, usbCapturePacketsTotal = 90, bleCapturePacketsTotal = 0,
        flags = 0, usbQueueDepth = 4, usbQueueCapacity = 32, bleQueueDepth = 0, bleQueueCapacity = 0, bleMtu = 0,
        bleConnectionIntervalUnits = 0, bleConnectionLatency = 0, bleSupervisionTimeoutUnits = 0, bleTxPhy = 0, bleRxPhy = 0,
    )
}
