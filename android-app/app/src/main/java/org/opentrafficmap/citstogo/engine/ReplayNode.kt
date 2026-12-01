package org.opentrafficmap.citstogo.engine

import java.io.Closeable
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import org.opentrafficmap.citstogo.bridge.PcapReader
import org.opentrafficmap.citstogo.bridge.PcapReplay
import org.opentrafficmap.citstogo.protocol.CitsPacket

internal class ReplayNode(
    parent: CoroutineScope,
    val session: SourceSession,
    private val open: () -> InputStream,
    private val elapsedUs: () -> Long,
    private val wallMs: () -> Long,
    private val emit: (EngineFrame) -> Unit,
    private val finished: (ReplayNode, Exception?) -> Unit,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : Closeable {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]) + dispatcher)
    private val closed = AtomicBoolean(false)
    private val stream = AtomicReference<InputStream?>()
    fun start() {
        scope.launch {
            try {
                runInterruptible {
                    open().buffered().use { input ->
                        stream.set(input)
                        if (closed.get()) return@use
                        var sequence = 0L
                        PcapReplay(elapsedUs, Thread::sleep).run(PcapReader(input), { !closed.get() }) { frame ->
                            emit(EngineFrame(session, CitsPacket(
                                sequence = ++sequence, timestampUs = frame.timestampUs,
                                frequencyMhz = frame.frequencyMhz ?: 0, rssiDbm = frame.rssiDbm ?: 0,
                                wifiType = 0, rxState = 0,
                                flags = if (frame.originalLength > frame.payload.size) CitsPacket.FLAG_TRUNCATED else 0,
                                originalLength = frame.originalLength, capturedLength = frame.payload.size, payload = frame.payload,
                            ), wallMs(), FrameDirection.UNKNOWN))
                        }
                    }
                }
                if (!closed.get()) finished(this@ReplayNode, null)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (!closed.get()) finished(this@ReplayNode, e) }
            finally { stream.set(null) }
        }
    }
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        scope.cancel()
        runCatching { stream.getAndSet(null)?.close() }
    }
}
