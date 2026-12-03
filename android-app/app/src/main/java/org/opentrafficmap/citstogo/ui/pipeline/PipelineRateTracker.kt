package org.opentrafficmap.citstogo.ui.pipeline

import org.opentrafficmap.citstogo.data.PipelineEdge
import org.opentrafficmap.citstogo.data.PipelineNodeId
import org.opentrafficmap.citstogo.data.PipelineNodeState
import org.opentrafficmap.citstogo.data.PipelineSnapshot
import org.opentrafficmap.citstogo.data.StageId
import org.opentrafficmap.citstogo.protocol.ItsPacketType

data class NodeRates(val inPerSecond: Double = 0.0, val outPerSecond: Double = 0.0, val dropsPerSecond: Double = 0.0)

/** Averages and worst cases over the tracker window; null when the stage ran no calls in it. */
data class StageUi(
    val id: StageId,
    val perSecond: Double = 0.0,
    val failed: Long = 0,
    val failedPerSecond: Double = 0.0,
    val averageMicros: Double? = null,
    val worstMicros: Double? = null,
)

data class MessageTypeUi(val type: ItsPacketType?, val count: Long, val perSecond: Double = 0.0)

data class PipelineNodeUi(
    val state: PipelineNodeState,
    val rates: NodeRates = NodeRates(),
    val history: List<Float> = emptyList(),
    val stages: List<StageUi> = emptyList(),
    val messages: List<MessageTypeUi> = emptyList(),
)

data class PipelineEdgeUi(val edge: PipelineEdge, val perSecond: Double = 0.0)

data class PipelineUiState(
    val sessionActive: Boolean = false,
    val nodes: List<PipelineNodeUi> = emptyList(),
    val edges: List<PipelineEdgeUi> = emptyList(),
) {
    fun node(id: PipelineNodeId): PipelineNodeUi? = nodes.firstOrNull { it.state.id == id }
    fun edge(from: PipelineNodeId, to: PipelineNodeId): PipelineEdgeUi? =
        edges.firstOrNull { it.edge.from == from && it.edge.to == to }
}

/**
 * Turns monotonic pipeline counters into smoothed per-second rates over a sliding window, and keeps a
 * short per-node history of output rates for sparklines. Counters that go backwards (a node was
 * replaced, a new session started) restart their window instead of producing negative rates.
 * Not thread-safe: feed it from one sequential collector.
 */
class PipelineRateTracker(
    private val windowMs: Long = 3_000,
    private val historyIntervalMs: Long = 1_000,
    private val historySize: Int = 60,
) {
    private val window = ArrayDeque<PipelineSnapshot>()
    private val history = mutableMapOf<PipelineNodeId, ArrayDeque<Float>>()
    private var lastHistoryAtMs: Long? = null

    fun update(snapshot: PipelineSnapshot, sessionActive: Boolean): PipelineUiState {
        val now = snapshot.sampledAtElapsedMs
        val newest = window.lastOrNull()
        if (newest != null && now < newest.sampledAtElapsedMs) {
            // Elapsed time went backwards: a different process or clock; start over.
            window.clear()
            history.clear()
            lastHistoryAtMs = null
        }
        if (newest == null || now > newest.sampledAtElapsedMs) window.addLast(snapshot)
        else window[window.lastIndex] = snapshot
        while (window.size > 2 && now - window[1].sampledAtElapsedMs >= windowMs) window.removeFirst()

        val nodes = snapshot.nodes.map { node ->
            val rates = NodeRates(
                inPerSecond = rate(now, node.accepted) { it.node(node.id)?.accepted },
                outPerSecond = rate(now, node.emitted) { it.node(node.id)?.emitted },
                dropsPerSecond = rate(now, node.dropped) { it.node(node.id)?.dropped },
            )
            val stages = node.stages.map { stage ->
                val calls = delta(stage.processed + stage.failed) { it.stage(node.id, stage.id)?.let { s -> s.processed + s.failed } }
                val nanos = delta(stage.totalNanos) { it.stage(node.id, stage.id)?.totalNanos }
                val worst = window.mapNotNull { it.stage(node.id, stage.id)?.maxNanos }.maxOrNull() ?: 0L
                StageUi(
                    id = stage.id,
                    perSecond = rate(now, stage.processed) { it.stage(node.id, stage.id)?.processed },
                    failed = stage.failed,
                    failedPerSecond = rate(now, stage.failed) { it.stage(node.id, stage.id)?.failed },
                    averageMicros = if (calls > 0) nanos / 1_000.0 / calls else null,
                    worstMicros = if (calls > 0) worst / 1_000.0 else null,
                )
            }
            val messages = node.messages.map { message ->
                MessageTypeUi(message.type, message.count,
                    rate(now, message.count) { sample -> sample.node(node.id)?.messages?.firstOrNull { it.type == message.type }?.count })
            }
            PipelineNodeUi(node, rates, stages = stages, messages = messages)
        }
        recordHistory(now, nodes)
        val withHistory = nodes.map { it.copy(history = history[it.state.id]?.toList().orEmpty()) }
        val edges = snapshot.edges.map { edge ->
            PipelineEdgeUi(edge, rate(now, edge.frames) { it.edge(edge.from, edge.to)?.frames })
        }
        return PipelineUiState(sessionActive, withHistory, edges)
    }

    /** Rate against the oldest sample in the window that still carries a comparable counter. */
    private inline fun rate(now: Long, current: Long, read: (PipelineSnapshot) -> Long?): Double {
        val (baseAt, base) = baseline(now, current, read)
        val elapsedMs = now - baseAt
        return if (elapsedMs <= 0) 0.0 else (current - base) * 1_000.0 / elapsedMs
    }

    private inline fun delta(current: Long, read: (PipelineSnapshot) -> Long?): Long = current - baseline(0, current, read).second

    /** Oldest (time, value) in the window from which the counter only grew; a reset ends the search. */
    private inline fun baseline(now: Long, current: Long, read: (PipelineSnapshot) -> Long?): Pair<Long, Long> {
        var baseAt = now
        var base = current
        for (sample in window.asReversed()) {
            val value = read(sample) ?: break
            if (value > current) break
            baseAt = sample.sampledAtElapsedMs
            base = value
        }
        return baseAt to base
    }

    private fun PipelineSnapshot.stage(node: PipelineNodeId, stage: StageId) = node(node)?.stages?.firstOrNull { it.id == stage }

    private fun recordHistory(now: Long, nodes: List<PipelineNodeUi>) {
        val last = lastHistoryAtMs
        if (last != null && now - last < historyIntervalMs) return
        lastHistoryAtMs = now
        val present = nodes.map { it.state.id }.toSet()
        history.keys.retainAll(present)
        nodes.forEach { node ->
            val samples = history.getOrPut(node.state.id) { ArrayDeque() }
            samples.addLast(node.rates.outPerSecond.toFloat())
            while (samples.size > historySize) samples.removeFirst()
        }
    }
}
