package org.opentrafficmap.citstogo.engine

import java.io.Closeable
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.opentrafficmap.citstogo.data.BrokerPhase
import org.opentrafficmap.citstogo.data.PublisherState
import org.opentrafficmap.citstogo.bridge.MiniMqttClient
import org.opentrafficmap.citstogo.bridge.MqttSpool

internal data class MqttConfiguration(val uri: String, val nodeId: String, val batchThreshold: Int, val maxAgeMs: Long)
internal data class BrokerState(val phase: BrokerPhase, val error: String? = null)
/** The disk spool and network are separate workers: a blocked socket never blocks frame delivery. */
internal class MqttPublisherNode(
    parent: CoroutineScope,
    private val spool: MqttSpool,
    private val appVersion: String,
    private val elapsedMs: () -> Long,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : FrameSink, Closeable {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]) + dispatcher)
    private val queue = Channel<EngineFrame>(4096)
    private val config = AtomicReference<MqttConfiguration?>()
    private val client = AtomicReference<MiniMqttClient?>()
    private val published = AtomicLong()
    private val dropped = AtomicLong()
    private val lifecycle = MutableStateFlow(BrokerState(BrokerPhase.Disabled))
    val broker = lifecycle.asStateFlow()
    @Volatile private var spoolError: String? = null
    @Volatile private var queued = spool.pendingCount()
    @Volatile private var spoolDropped = spool.capacityDrops()
    private val spoolWorker = scope.launch {
        for (frame in queue) {
            try {
                spool.append(frame.packet.payload)
                queued = spool.pendingCount()
                spoolDropped = spool.capacityDrops()
                spoolError = null
            } catch (e: Exception) {
                dropped.incrementAndGet()
                spoolError = "MQTT spool failed: ${e.message}"
            }
        }
    }
    private val networkWorker = scope.launch {
        while (isActive) {
            val requested = config.get()
            if (requested == null) { delay(100); continue }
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
                    var firstQueuedAt: Long? = null
                    while (isActive && config.get() === requested && broker.isConnected()) {
                        val now = elapsedMs()
                        val pending = spool.pendingCount()
                        if (pending == 0L) firstQueuedAt = null else if (firstQueuedAt == null) firstQueuedAt = now
                        if (pending > 0 && (pending >= requested.batchThreshold || now - (firstQueuedAt ?: now) >= requested.maxAgeMs)) {
                            val records = spool.readBatch(100)
                            if (records.isNotEmpty()) {
                                runInterruptible {
                                    records.forEach { broker.publishPacket(it.payload) }
                                    broker.flush()
                                }
                                spool.ack(records.last().nextOffset, records.size)
                                published.addAndGet(records.size.toLong())
                                queued = spool.pendingCount()
                                firstQueuedAt = if (queued > 0) firstQueuedAt else null
                            }
                        } else delay(50)
                        if (now - lastStatsAt >= 60_000) {
                            runInterruptible { broker.publishStats((now - connectedAt) / 1000) }
                            lastStatsAt = now
                        }
                    }
                    if (config.get() === requested) throw java.io.IOException("Broker disconnected")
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
                    while (isActive && config.get() === requested && elapsedMs() < until) delay(100)
                    retryMs = (retryMs * 2).coerceAtMost(60_000L)
                }
            }
        }
    }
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
    }
    override fun offer(frame: EngineFrame) {
        if (config.get() != null && !queue.trySend(frame).isSuccess) dropped.incrementAndGet()
    }
    fun state(): PublisherState {
        val connection = broker.value
        return PublisherState(connection.phase, published.get(), queued, dropped.get() + spoolDropped, spoolError ?: connection.error)
    }
    override fun close() {
        configure(null)
        queue.close()
        // Accepted frames become durable before the spool is closed; no network drain on stop.
        networkWorker.cancel()
        client.get()?.abandon()
        runBlocking { spoolWorker.join(); networkWorker.join() }
        spool.close()
        scope.cancel()
    }
}
