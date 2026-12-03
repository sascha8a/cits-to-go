package org.opentrafficmap.citstogo.engine

import java.io.Closeable
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import org.opentrafficmap.citstogo.pcap.PcapWriter

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.opentrafficmap.citstogo.data.OverflowPolicy
import org.opentrafficmap.citstogo.data.PipelineNodeId
import org.opentrafficmap.citstogo.data.PipelineNodeState
import org.opentrafficmap.citstogo.data.QueueName
import org.opentrafficmap.citstogo.data.RecorderState
import org.opentrafficmap.citstogo.data.WriterPhase

/** Owns exactly one document. On stop, accepted frames drain before the writer is finalized. */
internal class RecorderNode(
    parent: CoroutineScope,
    open: () -> OutputStream,
    private val onFailure: (RecorderNode, String) -> Unit,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    capacity: Int = 1024,
    previousFinalization: Job? = null,
) : FrameSink, NodeProbe, Closeable {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]) + dispatcher)
    private val queue = Channel<EngineFrame>(capacity)
    private val meter = QueueMeter(QueueName.RecorderChannel, capacity, OverflowPolicy.DropNewest)
    private val written = AtomicLong()
    private val dropped = AtomicLong()
    private val lifecycle = MutableStateFlow(WriterPhase.Opening)
    val phase = lifecycle.asStateFlow()
    @Volatile private var error: String? = null
    @OptIn(ExperimentalCoroutinesApi::class)
    private val worker = scope.launch {
        try {
            previousFinalization?.join()
            open().use { stream ->
                PcapWriter(stream).use { writer ->
                    lifecycle.compareAndSet(WriterPhase.Opening, WriterPhase.Recording)
                    // A periodic flush also makes a quiet/armed recorder's header visible.
                    while (true) {
                        // Select commits once: a flush deadline cannot cancel an already received frame.
                        val result = select {
                            queue.onReceiveCatching { it }
                            onTimeout(1_000) { null }
                        }
                        if (result == null) { writer.flush(); continue }
                        val frame = result.getOrNull() ?: break
                        meter.dequeued()
                        if (frame.direction == FrameDirection.TRANSMITTED) {
                            writer.writeRawPacket(frame.packet.payload, frame.observedAtMs * 1_000)
                        } else {
                            val recordedTimestamp = frame.packet.timestampUs.takeIf { frame.session.source == FrameSource.PCAP }
                            writer.writePacket(frame.packet, recordedTimestamp)
                        }
                        written.incrementAndGet()
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = "PCAP recording failed: ${e.message ?: e.javaClass.simpleName}"
            lifecycle.value = WriterPhase.Failed
            queue.close()
            while (queue.tryReceive().isSuccess) { meter.dequeued(); dropped.incrementAndGet() }
            onFailure(this@RecorderNode, error!!)
        } finally { if (error == null) lifecycle.value = WriterPhase.Stopped }
    }
    init { worker.invokeOnCompletion { scope.cancel() } }

    override fun offer(frame: EngineFrame) {
        if (queue.trySend(frame).isSuccess) meter.enqueued() else dropped.incrementAndGet()
    }
    fun state() = RecorderState(phase.value, written.get(), dropped.get(), error)
    override fun probe() = PipelineNodeState(PipelineNodeId.Recorder, phase.value,
        accepted = meter.accepted(), emitted = written.get(), dropped = dropped.get(), queues = listOf(meter.sample()), error = error)
    fun finish(): Job {
        lifecycle.update { if (it == WriterPhase.Recording || it == WriterPhase.Opening) WriterPhase.Finalizing else it }
        queue.close()
        return worker
    }
    override fun close() { runBlocking { finish().join() } }
}
