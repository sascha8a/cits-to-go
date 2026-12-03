package org.opentrafficmap.citstogo.engine

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.opentrafficmap.citstogo.data.OverflowPolicy
import org.opentrafficmap.citstogo.data.QueueGauge
import org.opentrafficmap.citstogo.data.QueueName
import org.opentrafficmap.citstogo.transport.CtgByteTransport
import org.opentrafficmap.citstogo.protocol.*

internal data class TxEnvelope(val requestId: Long, val packet: ByteArray)
internal enum class AttemptPhase { Created, Opening, Ready, Streaming, Failed, Closed }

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
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val previousClose: Job? = null,
) : Closeable {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]) + dispatcher)
    private val lifecycle = MutableStateFlow(AttemptPhase.Created)
    val phase = lifecycle.asStateFlow()
    private val transport = AtomicReference<CtgByteTransport?>()
    private val tx = Channel<TxEnvelope>(TX_CAPACITY)
    private val txMeter = QueueMeter(QueueName.TxChannel, TX_CAPACITY, OverflowPolicy.Reject)
    val connectedTransport: CtgByteTransport?
        get() = transport.get().takeIf { phase.value == AttemptPhase.Ready || phase.value == AttemptPhase.Streaming }
    @Volatile var description: String? = null
        private set

    fun connect() {
        if (!lifecycle.compareAndSet(AttemptPhase.Created, AttemptPhase.Opening)) return
        scope.launch {
            var candidate: CtgByteTransport? = null
            try {
                previousClose?.join()
                ensureActive()
                val opened = createTransport()
                candidate = opened
                transport.set(opened)
                if (phase.value != AttemptPhase.Opening) return@launch
                runInterruptible { openTransport(opened) }
                description = opened.description()
                if (!lifecycle.compareAndSet(AttemptPhase.Opening, AttemptPhase.Ready)) return@launch
                onReady(this@ConnectionNode)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { fail(e) }
            finally {
                if (connectedTransport == null && transport.compareAndSet(candidate, null)) runCatching { candidate?.close() }
            }
        }
    }

    /** Called once by the coordinator after accepting the ready event and attaching the graph. */
    fun startStreaming() {
        if (!lifecycle.compareAndSet(AttemptPhase.Ready, AttemptPhase.Streaming)) return
        val opened = connectedTransport ?: return
        val usb = session.source == FrameSource.USB
        val parser = SerialPacketReader(
            { packet -> if (phase.value == AttemptPhase.Streaming) onFrame(EngineFrame(session, packet, wallMs(), FrameDirection.RECEIVED)) },
            { if (phase.value == AttemptPhase.Streaming) onTx(this, it) },
            { if (phase.value == AttemptPhase.Streaming) onProtocolError(this, it) },
            { if (phase.value == AttemptPhase.Streaming) onStatistics(this, it) },
            diagnosticSource = "${if (usb) "USB" else "BLE"}.attempt-${session.id}",
        )
        scope.launch {
            val buffer = ByteArray(16 * 1024)
            var lastActivity = elapsedMs()
            try {
                while (isActive && phase.value == AttemptPhase.Streaming) {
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
                    txMeter.dequeued()
                    if (phase.value != AttemptPhase.Streaming) break
                    runInterruptible { opened.writeAll(CtgFrameEncoder.txRequest(request.requestId, request.packet), if (usb) 2_000 else 5_000) }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { fail(e) }
        }
    }

    fun transmit(request: TxEnvelope): Boolean {
        val accepted = phase.value == AttemptPhase.Streaming && tx.trySend(request).isSuccess
        if (accepted) txMeter.enqueued()
        return accepted
    }
    fun clearTx() { while (tx.tryReceive().isSuccess) txMeter.dequeued() }
    fun txQueue(): QueueGauge = txMeter.sample()
    private fun fail(error: Exception) {
        if (lifecycle.compareAndSet(AttemptPhase.Opening, AttemptPhase.Failed) ||
            lifecycle.compareAndSet(AttemptPhase.Streaming, AttemptPhase.Failed)
        ) onFailure(this, error)
    }
    private fun invalidate(): CtgByteTransport? {
        lifecycle.value = AttemptPhase.Closed
        tx.cancel()
        txMeter.cleared()
        val opened = transport.getAndSet(null)
        scope.cancel()
        return opened
    }

    fun retire(cleanupScope: CoroutineScope): Job {
        val opened = invalidate()
        return cleanupScope.launch(dispatcher) {
            runCatching { opened?.close() }
            previousClose?.join()
            scope.coroutineContext[Job]?.join()
        }
    }

    override fun close() {
        // Interrupts alone do not release native USB or GATT reads.
        runCatching { invalidate()?.close() }
    }

    private companion object {
        const val TX_CAPACITY = 64
    }
}
