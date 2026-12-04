package org.opentrafficmap.citstogo.engine

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.opentrafficmap.citstogo.data.OverflowPolicy
import org.opentrafficmap.citstogo.data.PipelineNodeState
import org.opentrafficmap.citstogo.data.QueueGauge
import org.opentrafficmap.citstogo.data.MessageCount
import org.opentrafficmap.citstogo.data.QueueName
import org.opentrafficmap.citstogo.data.StageId
import org.opentrafficmap.citstogo.data.StageMetrics
import org.opentrafficmap.citstogo.protocol.ItsPacketType

/** Read by the coordinator at publish time only; implementations must be cheap and non-blocking. */
internal fun interface NodeProbe {
    fun probe(): PipelineNodeState
}

/**
 * Depth accounting for a queue that cannot report its own size (a coroutine Channel).
 * Producers call [enqueued] after a successful offer and consumers call [dequeued] per element taken.
 */
internal class QueueMeter(val name: QueueName, val capacity: Int, val policy: OverflowPolicy) {
    private val depth = AtomicInteger()
    private val highWater = AtomicInteger()
    private val accepted = AtomicLong()

    fun enqueued() {
        accepted.incrementAndGet()
        val now = depth.incrementAndGet()
        highWater.accumulateAndGet(now, ::maxOf)
    }

    /**
     * Exact counterpart of [enqueued]: may transiently go one below zero when a consumer takes a
     * frame whose [enqueued] count is still in flight on the producer; it converges once that
     * count lands. Display readers clamp, so the transient is never shown.
     */
    fun dequeued() { depth.decrementAndGet() }

    /** Elements left behind when the queue is discarded; they are no longer in flight. */
    fun cleared() { depth.set(0) }

    fun accepted(): Long = accepted.get()
    fun depth(): Int = depth.get().coerceAtLeast(0)

    /** Returns the gauge and starts a new high-water window at the current depth. */
    fun sample(): QueueGauge {
        val current = depth.get().coerceAtLeast(0)
        val peak = highWater.getAndSet(current).coerceAtLeast(current)
        return QueueGauge(name, current, capacity, peak, policy)
    }
}

/** Times one synchronous step. Coordinator-thread only, like the stores it measures. */
internal class StageMeter(val id: StageId) {
    private var processed = 0L
    private var failed = 0L
    private var totalNanos = 0L
    private var windowMaxNanos = 0L

    fun record(nanos: Long, ok: Boolean) {
        val elapsed = nanos.coerceAtLeast(0)
        if (ok) processed++ else failed++
        totalNanos += elapsed
        if (elapsed > windowMaxNanos) windowMaxNanos = elapsed
    }

    inline fun <T> measure(block: () -> T): T {
        val start = System.nanoTime()
        var ok = false
        try {
            return block().also { ok = true }
        } finally {
            record(System.nanoTime() - start, ok)
        }
    }

    /** Starts a new worst-case window. */
    fun sample(): StageMetrics = StageMetrics(id, processed, failed, totalNanos, windowMaxNanos).also { windowMaxNanos = 0 }
}

/** Stage timings and message-type counts for the observation branch. Coordinator-thread only. */
internal class ObservationMetrics {
    val frame = StageMeter(StageId.Frame)
    val decoder = StageMeter(StageId.Decoder)
    val stations = StageMeter(StageId.Stations)
    val intersections = StageMeter(StageId.Intersections)
    val map = StageMeter(StageId.Map)
    val srem = StageMeter(StageId.Srem)
    private val all = listOf(frame, decoder, stations, intersections, map, srem)
    private val messages = LinkedHashMap<ItsPacketType?, Long>()

    fun countMessage(type: ItsPacketType?) { messages[type] = (messages[type] ?: 0L) + 1 }

    fun stages(): List<StageMetrics> = all.map { it.sample() }

    /** Most frequent first; the order is stable for equal counts so rows do not jump. */
    fun messages(): List<MessageCount> =
        messages.entries.sortedWith(compareByDescending<Map.Entry<ItsPacketType?, Long>> { it.value }
            .thenBy { it.key?.ordinal ?: Int.MAX_VALUE }).map { MessageCount(it.key, it.value) }
}
