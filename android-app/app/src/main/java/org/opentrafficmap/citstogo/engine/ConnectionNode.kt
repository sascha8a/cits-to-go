package org.opentrafficmap.citstogo.engine

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.opentrafficmap.citstogo.bridge.CtgByteTransport
import org.opentrafficmap.citstogo.protocol.*

internal data class TxEnvelope(val requestId: Long, val packet: ByteArray)

/** One transport attempt, one CTG parser, and one ordered TX queue. Never reused after close. */
internal class ConnectionNode(
    parent: CoroutineScope,
    val session: SourceSession,
    private val createTransport: () -> CtgByteTransport,
    private val openTransport: (CtgByteTransport) -> Unit,
    private val elapsedMs: () -> Long,
    private val wallMs: () -> Long,
    private val onReady: (ConnectionNode) -> Unit,
    private val onFailure: (ConnectionNode, Exception) -> Unit,
    private val onFrame: (EngineFrame) -> Unit,
    private val onTx: (ConnectionNode, CtgInboundFrame.TxResult) -> Unit,
    private val onProtocolError: (ConnectionNode, String) -> Unit,
    private val onStatistics: (ConnectionNode, FirmwareStatistics) -> Unit,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : Closeable {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]) + dispatcher)
    private val closed = AtomicBoolean(false)
    private val failed = AtomicBoolean(false)
    private val transport = AtomicReference<CtgByteTransport?>()
    private val tx = Channel<TxEnvelope>(64)
    @Volatile private var ready = false
    val connectedTransport: CtgByteTransport? get() = transport.get().takeIf { ready && !closed.get() }

    fun connect() {
        scope.launch {
            var candidate: CtgByteTransport? = null
            try {
                val opened = createTransport()
                candidate = opened
                transport.set(opened)
                if (closed.get()) return@launch
                runInterruptible { openTransport(opened) }
                if (closed.get()) return@launch
                ready = true
                onReady(this@ConnectionNode)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { fail(e) }
            finally { if (closed.get() || !ready) runCatching { candidate?.close() } }
        }
    }

    /** Called once by the coordinator after accepting the ready event and attaching the graph. */
    fun startStreaming() {
        val opened = connectedTransport ?: return
        val usb = session.source == FrameSource.USB
        val parser = SerialPacketReader(
            { packet -> if (!closed.get()) onFrame(EngineFrame(session, packet, wallMs(), FrameDirection.RECEIVED)) },
            { if (!closed.get()) onTx(this, it) },
            { if (!closed.get()) onProtocolError(this, it) },
            { if (!closed.get()) onStatistics(this, it) },
            diagnosticSource = if (usb) "USB" else "BLE",
        )
        scope.launch {
            val buffer = ByteArray(16 * 1024)
            var lastActivity = elapsedMs()
            try {
                while (isActive && !closed.get()) {
                    val count = runInterruptible { opened.read(buffer, 5_000) }
                    if (count > 0) {
                        lastActivity = elapsedMs()
                        parser.accept(buffer, count)
                    } else if (elapsedMs() - lastActivity > 15_000) {
                        throw IOException("${session.source} transport silent for 15s")
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { fail(e) }
        }
        scope.launch {
            try {
                for (request in tx) {
                    if (closed.get()) break
                    runInterruptible { opened.writeAll(CtgFrameEncoder.txRequest(request.requestId, request.packet), if (usb) 2_000 else 5_000) }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { fail(e) }
        }
    }

    fun transmit(request: TxEnvelope): Boolean = !closed.get() && !failed.get() && ready && tx.trySend(request).isSuccess
    fun clearTx() { while (tx.tryReceive().isSuccess) Unit }
    private fun fail(error: Exception) {
        if (!closed.get() && failed.compareAndSet(false, true)) onFailure(this, error)
    }
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        ready = false
        tx.cancel()
        scope.cancel()
        // Interrupts alone do not release native USB or GATT reads.
        runCatching { transport.getAndSet(null)?.close() }
    }
}
