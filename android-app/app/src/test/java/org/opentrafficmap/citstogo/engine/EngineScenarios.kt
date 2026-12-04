package org.opentrafficmap.citstogo.engine

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import kotlinx.coroutines.*
import org.opentrafficmap.citstogo.data.OverflowPolicy
import org.opentrafficmap.citstogo.data.WriterPhase
import org.opentrafficmap.citstogo.transport.CtgByteTransport
import org.opentrafficmap.citstogo.pcap.PcapReader
import org.opentrafficmap.citstogo.protocol.CitsPacket
import org.opentrafficmap.citstogo.protocol.Cobs
import org.opentrafficmap.citstogo.protocol.CtgFrameDecoder
import org.opentrafficmap.citstogo.transport.LinkFailure

internal object EngineScenarios {
    private val usb = SourceSession(1, FrameSource.USB)
    private val replay = SourceSession(2, FrameSource.PCAP)
    private fun frame(n: Long, token: SourceSession = usb, direction: FrameDirection = FrameDirection.RECEIVED) =
        EngineFrame(token, CitsPacket(n, 1_700_000_000_000_000L, 5900, -42, 0, 0, 0, 3, 3,
            byteArrayOf(1, 2, n.toByte())), 1_700_000_000_000L, direction)

    fun routing() {
        val observed = mutableListOf<EngineFrame>()
        val recorded = mutableListOf<EngineFrame>()
        val published = mutableListOf<EngineFrame>()
        val graph = FrameGraph(FrameSink { observed.add(it) })
        graph.setRecorder(FrameSink { recorded.add(it) })
        graph.setPublisher(FrameSink { published.add(it) })
        graph.activate(usb)
        check(graph.emit(frame(1)))
        check(graph.emit(frame(3)))
        check(graph.emit(frame(4, direction = FrameDirection.TRANSMITTED)))
        check(graph.stats().gaps == 1L)
        check(observed.size == 2 && recorded.size == 3 && published.size == 3)
        graph.activate(replay)
        check(!graph.emit(frame(5)))
        check(graph.emit(frame(1, replay)))
        check(observed.size == 3 && recorded.size == 3 && published.size == 3)
        graph.activate(replay, recordReplay = true, publishReplay = true)
        check(graph.emit(frame(2, replay)))
        check(recorded.size == 4 && published.size == 4)
        graph.deactivate()
        check(!graph.emit(frame(3, replay)))
        val flow = graph.flow()
        check(flow.toObservations == observed.size.toLong() && observed.size == 4 && flow.toRecorder == 4L && flow.toPublisher == 4L)
        check(flow.transmitted == 1L && flow.rejected == 2L)
        check(flow.activeSource == null && !flow.routesRecorder && !flow.routesPublisher)
        graph.activate(replay)
        check(graph.flow().activeSource == FrameSource.PCAP && !graph.flow().routesRecorder)
        graph.activate(usb)
        check(graph.flow().routesRecorder && graph.flow().routesPublisher)
    }

    fun overflow() {
        for (dropOldest in listOf(true, false)) {
            val mailbox = FrameMailbox(2, if (dropOldest) OverflowPolicy.DropOldest else OverflowPolicy.DropNewest)
            check(mailbox.offer(frame(1)))
            check(mailbox.offer(frame(2)))
            check(mailbox.offer(frame(3)) == dropOldest)
            check(mailbox.dropped() == 1L)
            check(mailbox.poll()!!.packet.sequence == if (dropOldest) 2L else 1L)
            check(mailbox.poll()!!.packet.sequence == if (dropOldest) 3L else 2L)
            check(mailbox.poll() == null)
        }
    }

    fun mailboxGauge() {
        val mailbox = FrameMailbox(4, OverflowPolicy.DropOldest)
        for (n in 1L..3L) check(mailbox.offer(frame(n)))
        mailbox.poll()
        check(mailbox.size() == 2 && mailbox.accepted() == 3L)
        val gauge = mailbox.sample(nowMs = 1_700_000_000_250L)
        check(gauge.depth == 2 && gauge.highWater == 3 && gauge.capacity == 4)
        check(gauge.oldestAgeMs == 250L && gauge.policy == OverflowPolicy.DropOldest)
        check(mailbox.sample(1_700_000_000_250L).highWater == 2)
        mailbox.discard()
        check(mailbox.sample(0).oldestAgeMs == null)
    }

    fun recorderProbeConservesFrames() = runBlocking {
        val node = RecorderNode(this, { ByteArrayOutputStream() }, { _, error -> error(error) })
        for (n in 1L..20L) node.offer(frame(n))
        node.close()
        val probe = node.probe()
        check(probe.id == org.opentrafficmap.citstogo.data.PipelineNodeId.Recorder)
        check(probe.accepted + probe.dropped == 20L)
        check(probe.accepted == probe.emitted + probe.queues.single().depth)
        check(probe.queues.single().depth == 0 && probe.phase == WriterPhase.Stopped)
    }

    fun recordingAndReplay() = runBlocking {
        val bytes = ByteArrayOutputStream()
        val node = RecorderNode(this, { bytes }, { _, error -> error(error) })
        for (n in 1L..20L) node.offer(frame(n))
        node.close()
        check(node.state().written == 20L && node.state().error == null && !node.state().active)
        val reader = PcapReader(ByteArrayInputStream(bytes.toByteArray()))
        for (n in 1L..20L) {
            val packet = reader.nextFrame()!!
            check(packet.payload.contentEquals(frame(n).packet.payload))
            check(packet.timestampUs == frame(n).packet.timestampUs)
            check(packet.rssiDbm == -42 && packet.frequencyMhz == 5900)
        }
        check(reader.nextFrame() == null)
        val frames = mutableListOf<EngineFrame>()
        val done = CompletableDeferred<Exception?>()
        val replayNode = ReplayNode(this, replay, { ByteArrayInputStream(bytes.toByteArray()) },
            { System.nanoTime() / 1000 }, { 1_700_000_000_000L }, { frames.add(it) }, { _, error -> done.complete(error) })
        replayNode.start()
        check(withTimeout(3000) { done.await() } == null)
        check(frames.size == 20 && frames.all { it.session == replay && it.packet.timestampUs == frame(1).packet.timestampUs })
        replayNode.close()

        val copy = ByteArrayOutputStream()
        val recording = RecorderNode(this, { copy }, { _, error -> error(error) })
        val fromPcap = frame(1, replay, FrameDirection.UNKNOWN)
        // Epoch timestamps from early captures must not be interpreted as firmware ticks.
        val earlyTimestamp = 42_000_123L
        recording.offer(fromPcap.copy(packet = fromPcap.packet.copy(timestampUs = earlyTimestamp)))
        recording.close()
        check(PcapReader(ByteArrayInputStream(copy.toByteArray())).nextFrame()?.timestampUs == earlyTimestamp)
    }

    fun recorderFailure() = runBlocking {
        val failed = CompletableDeferred<String>()
        val node = RecorderNode(this, { throw IOException("unavailable document") }, { _, error -> failed.complete(error) })
        val observed = mutableListOf<EngineFrame>()
        val published = mutableListOf<EngineFrame>()
        val graph = FrameGraph(FrameSink { observed.add(it) })
        graph.setRecorder(node)
        graph.setPublisher(FrameSink { published.add(it) })
        graph.activate(usb)
        check(withTimeout(3000) { failed.await() }.contains("unavailable document"))
        check(graph.emit(frame(1)))
        check(observed.size == 1 && published.size == 1)
        node.close()
        check(node.state().phase == WriterPhase.Failed && node.state().error != null && !node.state().active)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun recorderReplacementWaitsForFinalization() = runBlocking {
        val flushing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val stream = object : ByteArrayOutputStream() {
            override fun flush() {
                flushing.countDown()
                check(release.await(3, TimeUnit.SECONDS))
            }
        }
        val first = RecorderNode(this, { stream }, { _, error -> error(error) })
        first.offer(frame(1))
        val finalization = first.finish()
        try {
            check(flushing.await(3, TimeUnit.SECONDS))
            val openedReplacement = AtomicBoolean(false)
            val replacement = RecorderNode(
                this, { openedReplacement.set(true); ByteArrayOutputStream() }, { _, error -> error(error) },
                dispatcher = Dispatchers.Unconfined, previousFinalization = finalization,
            )
            check(!openedReplacement.get())
            check(first.phase.value == WriterPhase.Finalizing && replacement.phase.value == WriterPhase.Opening)
            replacement.offer(frame(2))
            val replacementFinalization = replacement.finish()
            release.countDown()
            withTimeout(3_000) { replacementFinalization.join() }
            check(openedReplacement.get() && replacement.state().written == 1L)
        } finally {
            release.countDown()
        }
    }

    fun cancelOpeningConnection() = runBlocking {        val entered = CountDownLatch(1)
        val closed = AtomicBoolean(false)
        val ready = AtomicBoolean(false)
        val transport = object : CtgByteTransport {
            override fun description() = "fake"
            override fun read(buffer: ByteArray, timeoutMs: Int) = 0
            override fun writeAll(buffer: ByteArray, timeoutMs: Int) = Unit
            override fun close() { closed.set(true) }
        }
        val node = ConnectionNode(this, usb, { transport }, {
            entered.countDown()
            Thread.sleep(30_000)
        }, { System.nanoTime() / 1_000_000 }, { 0L }, { ready.set(true) }, { _, _ -> }, {}, { _, _ -> }, { _, _ -> }, { _, _ -> })
        node.connect()
        check(entered.await(3, TimeUnit.SECONDS))
        node.close()
        check(closed.get() && !ready.get() && node.connectedTransport == null && node.phase.value == AttemptPhase.Closed)
    }

    /** Runs a node over [read] with short deadlines; returns how often it verified and why it failed. */
    private fun runUntilFailure(read: (ByteArray) -> Int): Pair<Int, Exception> = runBlocking {
        val failure = CompletableDeferred<Exception>()
        val verified = AtomicInteger()
        val transport = object : CtgByteTransport {
            override fun description() = "fake"
            override fun read(buffer: ByteArray, timeoutMs: Int): Int {
                Thread.sleep(10)
                return read(buffer)
            }
            override fun writeAll(buffer: ByteArray, timeoutMs: Int) = Unit
            override fun close() = Unit
        }
        val node = ConnectionNode(this, usb, { transport }, {}, { System.nanoTime() / 1_000_000 }, { 0L },
            { it.startStreaming() }, { _, error -> failure.complete(error) }, {}, { _, _ -> }, { _, _ -> }, { _, _ -> },
            onVerified = { verified.incrementAndGet() }, verifyTimeoutMs = 300, silenceTimeoutMs = 300)
        try {
            node.connect()
            val error = withTimeout(5_000) { failure.await() }
            verified.get() to error
        } finally {
            node.close()
        }
    }

    fun garbageIsNotAReceiver() {
        val (verified, error) = runUntilFailure { buffer -> byteArrayOf(1, 2, 3, 0).copyInto(buffer); 4 }
        check(verified == 0)
        check(LinkFailure.of(error) == LinkFailure.NoCtgData) { error.toString() }
    }

    fun firstFrameVerifiesOnceThenSilenceFails() {
        val frames = AtomicInteger()
        val record = txResultRecord()
        // Two valid records, then only bytes that never decode: they must not keep the link alive.
        val (verified, error) = runUntilFailure { buffer ->
            val bytes = if (frames.incrementAndGet() <= 2) record else byteArrayOf(1, 2, 0)
            bytes.copyInto(buffer)
            bytes.size
        }
        check(verified == 1)
        check(LinkFailure.of(error) == LinkFailure.Silent) { error.toString() }
    }

    /** A minimal valid CTG record: a TX result with its COBS delimiter. */
    private fun txResultRecord(): ByteArray {
        val decoded = ByteArray(CtgFrameDecoder.TX_RESULT_HEADER_LEN + CtgFrameDecoder.CRC_LEN)
        "CTG1".toByteArray(Charsets.US_ASCII).copyInto(decoded, 0)
        decoded[4] = 1
        decoded[5] = CtgFrameDecoder.TYPE_TX_RESULT.toByte()
        decoded[6] = CtgFrameDecoder.TX_RESULT_HEADER_LEN.toByte()
        val crc = CRC32().apply { update(decoded, 0, decoded.size - CtgFrameDecoder.CRC_LEN) }.value
        for (i in 0 until 4) decoded[decoded.size - CtgFrameDecoder.CRC_LEN + i] = (crc ushr (8 * i)).toByte()
        return Cobs.encode(decoded) + byteArrayOf(0)
    }

    fun replacementWaitsForNativeClose() = runBlocking {
        val closeStarted = CompletableDeferred<Unit>()
        val releaseClose = CountDownLatch(1)
        val opened = AtomicBoolean(false)
        fun transport(onClose: () -> Unit) = object : CtgByteTransport {
            override fun description() = "fake"
            override fun read(buffer: ByteArray, timeoutMs: Int) = 0
            override fun writeAll(buffer: ByteArray, timeoutMs: Int) = Unit
            override fun close() = onClose()
        }

        val firstReady = CompletableDeferred<Unit>()
        val first = ConnectionNode(this, usb, {
            transport {
                closeStarted.complete(Unit)
                check(releaseClose.await(5, TimeUnit.SECONDS))
            }
        }, {}, { 0L }, { 0L }, { firstReady.complete(Unit) }, { _, _ -> }, {}, { _, _ -> }, { _, _ -> }, { _, _ -> })
        first.connect()
        withTimeout(3_000) { firstReady.await() }
        val closing = first.retire(this)

        val replacementReady = CompletableDeferred<Unit>()
        val replacement = ConnectionNode(this, SourceSession(3, FrameSource.USB), {
            opened.set(true)
            transport {}
        }, {}, { 0L }, { 0L }, { replacementReady.complete(Unit) }, { _, _ -> }, {}, { _, _ -> }, { _, _ -> }, { _, _ -> },
            dispatcher = Dispatchers.Unconfined, previousClose = closing)
        try {
            withTimeout(3_000) { closeStarted.await() }
            check(first.phase.value == AttemptPhase.Closed)
            replacement.connect()
            check(!opened.get())
            releaseClose.countDown()
            withTimeout(3_000) { replacementReady.await() }
            check(opened.get())
        } finally {
            releaseClose.countDown()
            replacement.close()
        }
    }

    fun cancelOpeningReplay() = runBlocking {
        val entered = CountDownLatch(1)
        val ended = CountDownLatch(1)
        val calledBack = AtomicBoolean(false)
        val node = ReplayNode(this, replay, open = {
            entered.countDown()
            try { Thread.sleep(30_000) } finally { ended.countDown() }
            ByteArrayInputStream(byteArrayOf())
        }, elapsedUs = { 0 }, wallMs = { 0 }, emit = { calledBack.set(true) },
            finished = { _, _ -> calledBack.set(true) }, opened = { calledBack.set(true) })
        check(run { node.start(); entered.await(3, TimeUnit.SECONDS) })
        node.close()
        check(ended.await(3, TimeUnit.SECONDS))
        check(node.phase.value == PlaybackPhase.Closed && !calledBack.get())
    }
}

fun main() {
    val cases = listOf("routing and generation fencing" to EngineScenarios::routing,
        "bounded queue overflow and ordering" to EngineScenarios::overflow,
        "mailbox depth, high-water and head age" to EngineScenarios::mailboxGauge,
        "recorder probe conserves frames" to EngineScenarios::recorderProbeConservesFrames,
        "recorder drain, PCAP round trip and replay EOF" to EngineScenarios::recordingAndReplay,
        "recorder failure" to EngineScenarios::recorderFailure,
        "recorder replacement during finalization" to EngineScenarios::recorderReplacementWaitsForFinalization,
        "garbage is not a receiver" to EngineScenarios::garbageIsNotAReceiver,
        "verification and silence" to EngineScenarios::firstFrameVerifiesOnceThenSilenceFails,
         "cancel opening transport" to EngineScenarios::cancelOpeningConnection,
         "replacement waits for native close" to EngineScenarios::replacementWaitsForNativeClose,
        "cancel opening replay" to EngineScenarios::cancelOpeningReplay)
    for ((name, run) in cases) { run(); println("PASS: $name") }
}
