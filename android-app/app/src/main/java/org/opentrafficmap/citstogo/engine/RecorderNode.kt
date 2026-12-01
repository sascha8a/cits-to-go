package org.opentrafficmap.citstogo.engine

import java.io.Closeable
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import org.opentrafficmap.citstogo.bridge.PcapWriter

internal data class RecorderState(val active: Boolean, val written: Long, val dropped: Long, val error: String?, val phase: String = if (active) "Recording" else "Stopped")

/** Owns exactly one document. On stop, accepted frames drain before the writer is finalized. */
internal class RecorderNode(
    parent: CoroutineScope,
    open: () -> OutputStream,
    private val onFailure: (RecorderNode, String) -> Unit,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    capacity: Int = 1024,
    previousFinalization: Job? = null,
) : FrameSink, Closeable {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]) + dispatcher)
    private val queue = Channel<EngineFrame>(capacity)
    private val written = AtomicLong()
    private val dropped = AtomicLong()
    @Volatile private var active = true
    @Volatile private var phase = "Opening"
    @Volatile private var error: String? = null
    @OptIn(ExperimentalCoroutinesApi::class)
    private val worker = scope.launch {
        try {
            previousFinalization?.join()
            open().use { stream ->
                PcapWriter(stream).use { writer ->
                    phase = "Recording"
                    // A periodic flush also makes a quiet/armed recorder's header visible.
                    while (true) {
                        // Select commits once: a flush deadline cannot cancel an already received frame.
                        val result = select {
                            queue.onReceiveCatching { it }
                            onTimeout(1_000) { null }
                        }
                        if (result == null) { writer.flush(); continue }
                        val frame = result.getOrNull() ?: break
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
            phase = "Failed"
            error = "PCAP recording failed: ${e.message ?: e.javaClass.simpleName}"
            queue.close()
            while (queue.tryReceive().isSuccess) dropped.incrementAndGet()
            onFailure(this@RecorderNode, error!!)
        } finally { active = false; if (error == null) phase = "Stopped" }
    }
    init { worker.invokeOnCompletion { scope.cancel() } }

    override fun offer(frame: EngineFrame) { if (!queue.trySend(frame).isSuccess) dropped.incrementAndGet() }
    fun state() = RecorderState(active, written.get(), dropped.get(), error, phase)
    fun finish(): Job {
        queue.close()
        return worker
    }
    override fun close() { runBlocking { finish().join() } }
}
