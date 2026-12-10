package org.opentrafficmap.citstogo.data

import org.opentrafficmap.citstogo.gnss.FilterKind
import org.opentrafficmap.citstogo.gnss.FixType

import org.opentrafficmap.citstogo.protocol.ItsPacketType

/** Coarse status shared by every node phase, so the pipeline view can colour nodes uniformly. */
enum class NodeStatus { Idle, Starting, Running, Degraded, Failed }

/** Implemented by each node's own phase enum; the enum keeps its detail, this adds the common status. */
interface NodePhase {
    val status: NodeStatus
}

/** What a bounded queue does when it is full. Mirrors the queue contract in ARCHITECTURE.md. */
enum class OverflowPolicy { DropOldest, DropNewest, Reject, Disconnect, EvictOldest }

enum class PipelineNodeId { Firmware, Source, Graph, Observations, Recorder, Mqtt, Gnss, Tx }

enum class QueueName { FirmwareUsb, FirmwareBle, BleInput, Mailbox, RecorderChannel, MqttIngress, TxChannel }

/**
 * Point-in-time queue fill. [highWater] is the deepest fill since the previous sample, so short bursts
 * between ~100 ms snapshots stay visible. [oldestAgeMs] is how long the head element has been waiting.
 */
data class QueueGauge(
    val name: QueueName,
    val depth: Int,
    val capacity: Int,
    val highWater: Int = depth,
    val policy: OverflowPolicy,
    val oldestAgeMs: Long? = null,
) {
    val fill: Float get() = if (capacity <= 0) 0f else (depth.toFloat() / capacity).coerceIn(0f, 1f)
    val highWaterFill: Float get() = if (capacity <= 0) 0f else (highWater.toFloat() / capacity).coerceIn(0f, 1f)
}

/** Synchronous steps inside a node. They share the node's queue, so they are not graph nodes. */
enum class StageId { Frame, Decoder, Stations, Intersections, Map, Srem }

/**
 * One step's work. [processed], [failed] and [totalNanos] are monotonic, so rates and averages come from
 * differences between snapshots. [maxNanos] is the slowest single call since the previous sample.
 */
data class StageMetrics(
    val id: StageId,
    val processed: Long = 0,
    val failed: Long = 0,
    val totalNanos: Long = 0,
    val maxNanos: Long = 0,
)

/** Frames decoded per ITS message type; a null [type] is a frame without a recognised ITS PDU. */
data class MessageCount(val type: ItsPacketType?, val count: Long)

/** Monotonic counters for one node; they may reset when the node is replaced (new recorder, new session). */
data class PipelineNodeState(
    val id: PipelineNodeId,
    val phase: NodePhase? = null,
    val status: NodeStatus = phase?.status ?: NodeStatus.Idle,
    val accepted: Long = 0,
    val emitted: Long = 0,
    val dropped: Long = 0,
    val queues: List<QueueGauge> = emptyList(),
    val error: String? = null,
    val stages: List<StageMetrics> = emptyList(),
    val messages: List<MessageCount> = emptyList(),
    val position: PositionDetail? = null,
)

/** What the GNSS node knows beyond its counters. */
data class PositionDetail(
    /** Radius containing the true position with 95 %, null without an estimate. */
    val accuracy95M: Double? = null,
    val satellitesUsed: Int? = null,
    val satellitesVisible: Int? = null,
    val dualFrequency: Boolean = false,
    val filter: FilterKind = FilterKind.ConstantVelocity,
    val imuActive: Boolean = false,
    val fixType: FixType? = null,
    val recording: Boolean = false,
    val replaying: Boolean = false,
)

/** A currently routed connection between two nodes and the frames that crossed it. */
data class PipelineEdge(val from: PipelineNodeId, val to: PipelineNodeId, val frames: Long)

data class PipelineSnapshot(
    val sampledAtElapsedMs: Long = 0,
    val nodes: List<PipelineNodeState> = emptyList(),
    val edges: List<PipelineEdge> = emptyList(),
) {
    fun node(id: PipelineNodeId): PipelineNodeState? = nodes.firstOrNull { it.id == id }
    fun edge(from: PipelineNodeId, to: PipelineNodeId): PipelineEdge? = edges.firstOrNull { it.from == from && it.to == to }
}
