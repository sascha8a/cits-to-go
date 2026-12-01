package org.opentrafficmap.citstogo.engine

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

internal class FrameGraph(private val observations: FrameSink) {
    private var stats = GraphStats()
    private val sequence = CaptureSequenceTracker()
    @Synchronized fun stats(): GraphStats = stats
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
        if (frame.session != active) return false
        val replay = frame.session.source == FrameSource.PCAP
        if (frame.direction != FrameDirection.TRANSMITTED) {
            stats = stats.copy(received = stats.received + 1,
                truncated = stats.truncated + if (frame.packet.truncated) 1 else 0,
                gaps = stats.gaps + if (replay) 0 else sequence.observe(frame.packet.sequence),
                replayed = stats.replayed + if (replay) 1 else 0)
            observations.offer(frame)
        }
        if (!replay || replayRecording) recorder?.offer(frame)
        if (!replay || replayPublishing) publisher?.offer(frame)
        return true
    }
}

/** Ordered bounded mailbox with explicit drop-oldest/drop-newest policies. No blocking on producers. */
internal class FrameMailbox(private val capacity: Int, private val dropOldest: Boolean) {
    init { require(capacity > 0) }
    private val frames = ArrayDeque<EngineFrame>()
    private var lost = 0L
    @Synchronized fun offer(frame: EngineFrame): Boolean {
        if (frames.size == capacity) {
            lost++
            if (!dropOldest) return false
            frames.removeFirst()
        }
        frames.add(frame)
        return true
    }
    @Synchronized fun poll(): EngineFrame? = frames.removeFirstOrNull()
    @Synchronized fun isEmpty(): Boolean = frames.isEmpty()
    @Synchronized fun dropped(): Long = lost
    @Synchronized fun discard() { lost += frames.size; frames.clear() }
}
