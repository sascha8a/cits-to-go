package org.opentrafficmap.citstogo.engine

import org.opentrafficmap.citstogo.data.OverflowPolicy
import org.opentrafficmap.citstogo.data.QueueGauge
import org.opentrafficmap.citstogo.data.QueueName
import org.opentrafficmap.citstogo.protocol.CitsPacket
import org.opentrafficmap.citstogo.protocol.CaptureSequenceTracker

internal enum class FrameSource { USB, BLUETOOTH, PCAP }
internal enum class FrameDirection { RECEIVED, TRANSMITTED, UNKNOWN }
internal data class SourceSession(val id: Long, val source: FrameSource)

/** A producer transfers ownership of packet.payload here. Consumers must never mutate it. */
internal data class EngineFrame(
    val session: SourceSession,
    val packet: CitsPacket,
    val observedAtMs: Long,
    val direction: FrameDirection,
)

internal fun interface FrameSink {
    /** Must be non-blocking. Each sink owns its overflow policy and loss accounting. */
    fun offer(frame: EngineFrame)
}

/** Session fence and explicit fan-out. The lock protects topology, not consumer I/O. */
internal data class GraphStats(val received: Long = 0, val truncated: Long = 0, val gaps: Long = 0, val replayed: Long = 0)

/** Per-branch fan-out counts. A route is present only while frames of the active session would take it. */
internal data class GraphFlow(
    val transmitted: Long = 0,
    val rejected: Long = 0,
    val toObservations: Long = 0,
    val toRecorder: Long = 0,
    val toPublisher: Long = 0,
    val activeSource: FrameSource? = null,
    val routesRecorder: Boolean = false,
    val routesPublisher: Boolean = false,
)

internal class FrameGraph(private val observations: FrameSink) {
    private var stats = GraphStats()
    private var flow = GraphFlow()
    private val sequence = CaptureSequenceTracker()
    @Synchronized fun stats(): GraphStats = stats
    @Synchronized fun flow(): GraphFlow {
        val replay = active?.source == FrameSource.PCAP
        return flow.copy(
            activeSource = active?.source,
            routesRecorder = active != null && recorder != null && (!replay || replayRecording),
            routesPublisher = active != null && publisher != null && (!replay || replayPublishing),
        )
    }
    private var active: SourceSession? = null
    private var recorder: FrameSink? = null
    private var publisher: FrameSink? = null
    private var replayRecording = false
    private var replayPublishing = false

    @Synchronized fun activate(session: SourceSession, recordReplay: Boolean = false, publishReplay: Boolean = false) {
        active = session
        sequence.reset()
        if (session.source == FrameSource.PCAP) stats = stats.copy(replayed = 0)
        replayRecording = recordReplay
        replayPublishing = publishReplay
    }

    @Synchronized fun deactivate() { active = null }
    @Synchronized fun setRecorder(sink: FrameSink?) { recorder = sink }
    @Synchronized fun setPublisher(sink: FrameSink?) { publisher = sink }

    @Synchronized fun emit(frame: EngineFrame): Boolean {
        if (frame.session != active) {
            flow = flow.copy(rejected = flow.rejected + 1)
            return false
        }
        val replay = frame.session.source == FrameSource.PCAP
        if (frame.direction == FrameDirection.TRANSMITTED) flow = flow.copy(transmitted = flow.transmitted + 1)
        else {
            stats = stats.copy(received = stats.received + 1,
                truncated = stats.truncated + if (frame.packet.truncated) 1 else 0,
                gaps = stats.gaps + if (replay) 0 else sequence.observe(frame.packet.sequence),
                replayed = stats.replayed + if (replay) 1 else 0)
            flow = flow.copy(toObservations = flow.toObservations + 1)
            observations.offer(frame)
        }
        if (!replay || replayRecording) recorder?.let {
            flow = flow.copy(toRecorder = flow.toRecorder + 1)
            it.offer(frame)
        }
        if (!replay || replayPublishing) publisher?.let {
            flow = flow.copy(toPublisher = flow.toPublisher + 1)
            it.offer(frame)
        }
        return true
    }
}

/** Ordered bounded mailbox with an explicit drop-oldest/drop-newest policy. No blocking on producers. */
internal class FrameMailbox(private val capacity: Int, val policy: OverflowPolicy) {
    init {
        require(capacity > 0)
        require(policy == OverflowPolicy.DropOldest || policy == OverflowPolicy.DropNewest)
    }
    private val frames = ArrayDeque<EngineFrame>()
    private var lost = 0L
    private var accepted = 0L
    private var highWater = 0
    @Synchronized fun offer(frame: EngineFrame): Boolean {
        if (frames.size == capacity) {
            lost++
            if (policy == OverflowPolicy.DropNewest) return false
            frames.removeFirst()
        }
        frames.add(frame)
        accepted++
        if (frames.size > highWater) highWater = frames.size
        return true
    }
    @Synchronized fun poll(): EngineFrame? = frames.removeFirstOrNull()
    @Synchronized fun isEmpty(): Boolean = frames.isEmpty()
    @Synchronized fun size(): Int = frames.size
    @Synchronized fun dropped(): Long = lost
    @Synchronized fun accepted(): Long = accepted
    @Synchronized fun discard() { lost += frames.size; frames.clear() }

    /** Starts a new high-water window. [nowMs] is wall time, comparable to [EngineFrame.observedAtMs]. */
    @Synchronized fun sample(nowMs: Long): QueueGauge {
        val peak = maxOf(highWater, frames.size)
        highWater = frames.size
        val oldest = frames.firstOrNull()?.let { (nowMs - it.observedAtMs).coerceAtLeast(0) }
        return QueueGauge(QueueName.Mailbox, frames.size, capacity, peak, policy, oldest)
    }
}
