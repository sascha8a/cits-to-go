package org.opentrafficmap.citstogo.engine

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import org.opentrafficmap.citstogo.data.BrokerPhase
import org.opentrafficmap.citstogo.data.OverflowPolicy
import org.opentrafficmap.citstogo.data.PipelineNodeId
import org.opentrafficmap.citstogo.data.PipelineNodeState
import org.opentrafficmap.citstogo.data.PublisherState
import org.opentrafficmap.citstogo.data.QueueName
import org.opentrafficmap.citstogo.mqtt.MiniMqttClient

internal data class MqttConfiguration(val uri: String, val nodeId: String, val batchThreshold: Int, val maxAgeMs: Long)
internal data class BrokerState(val phase: BrokerPhase, val error: String? = null)

/**
 * Real-time publisher. Frames go straight from the bounded ingress queue to the socket; a frame older
 * than [FRESHNESS_MS] when it reaches a batch is dropped and counted, so a broker returning after an
 * outage receives fresh traffic instead of a stale backlog. The PCAP recording remains the durable
 * record of a capture; a disabled publisher keeps nothing for a later enablement.
 */
internal class MqttPublisherNode(
    parent: CoroutineScope,
    private val appVersion: String,
    /** Monotonic clock for backoff and batch-window timing. */
    private val elapsedMs: () -> Long,
    /** Wall clock comparable to [EngineFrame.observedAtMs], for frame freshness. */
    private val wallMs: () -> Long,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : FrameSink, NodeProbe, Closeable {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]) + dispatcher)
    private val queue = Channel<EngineFrame>(INGRESS_CAPACITY)
    private val meter = QueueMeter(QueueName.MqttIngress, INGRESS_CAPACITY, OverflowPolicy.DropOldest)
    private val config = AtomicReference<MqttConfiguration?>()
    private val client = AtomicReference<MiniMqttClient?>()
    private val published = AtomicLong()
    private val dropped = AtomicLong()
    private val lifecycle = MutableStateFlow(BrokerState(BrokerPhase.Disabled))
    val broker = lifecycle.asStateFlow()
    private val networkWorker = scope.launch {
        while (isActive) {
            val requested = config.get()
            if (requested == null) { delay(POLL_MS); continue }
            var retryMs = 1_000L
            while (isActive && config.get() === requested) {
                val broker = MiniMqttClient()
                client.set(broker)
                var failed = false
                try {
                    if (config.get() !== requested) break
                    transition(requested, BrokerPhase.Connecting)
                    runInterruptible { broker.connect(requested.uri, requested.nodeId, appVersion) }
                    if (config.get() !== requested) break
                    transition(requested, BrokerPhase.Connected)
                    retryMs = 1_000
                    val connectedAt = elapsedMs()
                    var lastStatsAt = connectedAt
                    while (isActive && config.get() === requested && broker.isConnected()) {
                        val now = elapsedMs()
                        if (now - lastStatsAt >= STATS_INTERVAL_MS) {
                            runInterruptible { broker.publishStats((now - connectedAt) / 1_000) }
                            lastStatsAt = now
                        }
                        val first = receiveWithin(POLL_MS) ?: continue
                        meter.dequeued()
                        val batch = ArrayList<EngineFrame>(minOf(requested.batchThreshold, MAX_BATCH).coerceAtLeast(1))
                        batch.add(first)
                        val deadline = elapsedMs() + requested.maxAgeMs
                        while (batch.size < requested.batchThreshold && batch.size < MAX_BATCH && config.get() === requested) {
                            val remaining = deadline - elapsedMs()
                            if (remaining <= 0) break
                            val next = receiveWithin(remaining) ?: break
                            meter.dequeued()
                            batch.add(next)
                        }
                        publishBatch(broker, batch)
                    }
                    if (config.get() === requested) throw IOException("Broker disconnected")
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (config.get() === requested) {
                        failed = true
                        transition(requested, BrokerPhase.Reconnecting, "MQTT connection/publish failed: ${e.message}")
                    }
                } finally {
                    // Closing a broken socket must not wait on a graceful goodbye.
                    broker.abandon()
                    runCatching { broker.close() }
                    client.compareAndSet(broker, null)
                }
                if (failed) {
                    val until = elapsedMs() + retryMs
                    while (isActive && config.get() === requested && elapsedMs() < until) delay(POLL_MS)
                    retryMs = (retryMs * 2).coerceAtMost(60_000L)
                }
            }
        }
    }

    /**
     * Receives within [timeoutMs]. Select commits once, so a frame handed over at the exact timeout
     * cannot be cancelled with its result discarded the way [withTimeoutOrNull] around
     * [Channel.receive] can; such a lost frame would also stay uncounted and permanently skew the
     * queue gauge by one.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun receiveWithin(timeoutMs: Long): EngineFrame? = select {
        queue.onReceiveCatching { it.getOrNull() }
        onTimeout(timeoutMs) { null }
    }

    /** Publishes the fresh frames of one batch; a failed socket costs the whole batch. */
    private suspend fun publishBatch(broker: MiniMqttClient, batch: List<EngineFrame>) {
        var fresh = 0
        var stale = 0
        try {
            runInterruptible {
                val payloads = ArrayList<ByteArray>(batch.size)
                for (frame in batch) if (isStale(frame)) stale++ else payloads.add(frame.packet.payload)
                payloads.forEach(broker::publishPacket)
                broker.flush()
                fresh = payloads.size
            }
            published.addAndGet(fresh.toLong())
            dropped.addAndGet(stale.toLong())
        } catch (e: Exception) {
            // A failed socket costs the whole batch; the reconnect loop starts the next one clean.
            dropped.addAndGet(batch.size.toLong())
            throw e
        }
    }

    /** A frame older than [FRESHNESS_MS] no longer describes current traffic; it is dropped, not published. */
    private fun isStale(frame: EngineFrame): Boolean = wallMs() - frame.observedAtMs > FRESHNESS_MS

    @Synchronized private fun transition(owner: MqttConfiguration, next: BrokerPhase, error: String? = null) {
        if (config.get() !== owner) return
        lifecycle.value = BrokerState(next, error)
    }

    @Synchronized fun configure(requested: MqttConfiguration?) {
        val previous = config.get()
        if (previous == requested) return
        val previousClient = client.get()
        config.set(requested)
        lifecycle.value = BrokerState(if (requested == null) BrokerPhase.Disabled else BrokerPhase.Connecting)
        if (previousClient != null) scope.launch { previousClient.abandon() }
        if (requested == null) shedQueue()
    }

    override fun offer(frame: EngineFrame) {
        if (config.get() == null) return
        if (queue.trySend(frame).isSuccess) { meter.enqueued(); return }
        // Full: shed the oldest queued frame so the freshest traffic survives a blocked broker.
        if (queue.tryReceive().getOrNull() != null) { meter.dequeued(); dropped.incrementAndGet() }
        if (queue.trySend(frame).isSuccess) meter.enqueued() else dropped.incrementAndGet()
    }

    /** Drops everything still queued without publishing; every frame is counted. */
    private fun shedQueue() {
        while (queue.tryReceive().getOrNull() != null) {
            meter.dequeued()
            dropped.incrementAndGet()
        }
    }

    fun state(): PublisherState {
        val connection = broker.value
        return PublisherState(connection.phase, published.get(), meter.depth().toLong(), dropped.get(), connection.error)
    }

    override fun probe(): PipelineNodeState {
        val connection = broker.value
        return PipelineNodeState(PipelineNodeId.Mqtt, connection.phase, accepted = meter.accepted(), emitted = published.get(),
            dropped = dropped.get(), queues = listOf(meter.sample()), error = connection.error)
    }

    override fun close() {
        configure(null)
        queue.close()
        networkWorker.cancel()
        client.get()?.abandon()
        runBlocking { networkWorker.join() }
        scope.cancel()
    }

    private companion object {
        const val INGRESS_CAPACITY = 4096

        /** Frames older than this are dropped instead of published; MQTT carries real-time traffic only. */
        const val FRESHNESS_MS = 2_000L
        const val POLL_MS = 50L
        const val MAX_BATCH = 100
        const val STATS_INTERVAL_MS = 60_000L
    }
}
