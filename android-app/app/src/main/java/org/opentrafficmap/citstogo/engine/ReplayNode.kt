package org.opentrafficmap.citstogo.engine

import java.io.Closeable
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.opentrafficmap.citstogo.bridge.PcapReader
import org.opentrafficmap.citstogo.bridge.PcapReplay
import org.opentrafficmap.citstogo.protocol.CitsPacket

internal enum class PlaybackPhase { Created, Opening, Playing, Complete, Failed, Closed }

internal class ReplayNode(
    parent: CoroutineScope,
    val session: SourceSession,
    private val open: () -> InputStream,
    private val elapsedUs: () -> Long,
    private val wallMs: () -> Long,
    private val emit: (EngineFrame) -> Unit,
    private val finished: (ReplayNode, Exception?) -> Unit,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val opened: (ReplayNode) -> Unit = {},
) : Closeable {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]) + dispatcher)
    private val lifecycle = MutableStateFlow(PlaybackPhase.Created)
    val phase = lifecycle.asStateFlow()
    private val stream = AtomicReference<InputStream?>()
    fun start() {
        if (!lifecycle.compareAndSet(PlaybackPhase.Created, PlaybackPhase.Opening)) return
        scope.launch {
            try {
                runInterruptible {
                    open().buffered().use { input ->
                        stream.set(input)
                        if (phase.value != PlaybackPhase.Opening) return@use
                        var sequence = 0L
                        val reader = PcapReader(input)
                        if (!lifecycle.compareAndSet(PlaybackPhase.Opening, PlaybackPhase.Playing)) return@use
                        opened(this@ReplayNode)
                        PcapReplay(elapsedUs, Thread::sleep).run(reader, { phase.value == PlaybackPhase.Playing }) { frame ->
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
                if (lifecycle.compareAndSet(PlaybackPhase.Playing, PlaybackPhase.Complete)) finished(this@ReplayNode, null)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (lifecycle.compareAndSet(PlaybackPhase.Opening, PlaybackPhase.Failed) ||
                    lifecycle.compareAndSet(PlaybackPhase.Playing, PlaybackPhase.Failed)
                ) finished(this@ReplayNode, e)
            }
            finally { stream.set(null) }
        }
    }
    private fun invalidate(): InputStream? {
        lifecycle.value = PlaybackPhase.Closed
        val input = stream.getAndSet(null)
        scope.cancel()
        return input
    }

    fun retire(cleanupScope: CoroutineScope): Job {
        val input = invalidate()
        return cleanupScope.launch(dispatcher) { runCatching { input?.close() } }
    }

    override fun close() {
        runCatching { invalidate()?.close() }
    }
}
