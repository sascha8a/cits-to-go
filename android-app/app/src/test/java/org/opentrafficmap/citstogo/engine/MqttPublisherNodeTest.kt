package org.opentrafficmap.citstogo.engine

import java.io.DataInputStream
import java.net.ServerSocket
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentrafficmap.citstogo.data.BrokerPhase
import org.opentrafficmap.citstogo.protocol.CitsPacket

/**
 * Real-time publishing contract of the MQTT node, against a real socket on localhost: fresh frames are
 * published, frames older than the freshness window are dropped and counted, the ingress sheds the
 * oldest frame when it is full, and a disabled publisher keeps nothing for a later enablement.
 */
class MqttPublisherNodeTest {
    private val now = 1_700_000_000_000L

    private fun frame(n: Long, observedAtMs: Long = now, payload: ByteArray = byteArrayOf(1, 2, n.toByte())) =
        EngineFrame(SourceSession(1, FrameSource.USB), CitsPacket(n, 0, 5900, -42, 0, 0, 0, 3, 3, payload),
            observedAtMs, FrameDirection.RECEIVED)

    @Test
    fun publishesFreshFramesAndDropsStaleOnes() = runBlocking {
        val broker = FakeBroker()
        try {
            MqttPublisherNode(this, "test", { System.nanoTime() / 1_000_000 }, { now }).use { node ->
                node.configure(MqttConfiguration("mqtt://127.0.0.1:${broker.port}", "test", 10, 200))
                withTimeout(3_000) { node.broker.first { it.phase == BrokerPhase.Connected } }
                node.offer(frame(1, observedAtMs = now - 10_000, payload = "stale".toByteArray()))
                node.offer(frame(2, payload = "fresh".toByteArray()))
                assertTrue("the fresh frame never reached the broker: ${broker.packets}",
                    awaitUntil { broker.packets.contains("fresh") })
                assertTrue("counters never settled: ${node.state()}",
                    awaitUntil { node.state().published == 1L && node.state().dropped == 1L })
                assertTrue("the stale frame was published: ${broker.packets}", "stale" !in broker.packets)
                val probe = node.probe()
                assertEquals(2L, probe.accepted)
                assertEquals(1L, probe.emitted)
                assertEquals(1L, probe.dropped)
                assertEquals(0, probe.queues.single().depth)
            }
        } finally {
            broker.close()
        }
    }

    @Test
    fun brokerOutageKeepsFreshFramesQueuedAndDisabledShedsThem() = runBlocking {
        MqttPublisherNode(this, "test", { System.nanoTime() / 1_000_000 }, { now }).use { node ->
            node.configure(MqttConfiguration("unsupported://broker", "test", 1, 0))
            node.offer(frame(1))
            withTimeout(3_000) { node.broker.first { it.phase == BrokerPhase.Reconnecting } }
            val probe = node.probe()
            assertEquals(1, probe.queues.single().depth)
            assertEquals(0L, probe.dropped)
            node.configure(null)
            assertEquals(BrokerPhase.Disabled, node.broker.value.phase)
            assertEquals(1L, node.state().dropped)
            assertEquals(0L, node.state().queued)
        }
    }

    @Test
    fun ingressShedsTheOldestFrameWhenFull() = runBlocking {
        MqttPublisherNode(this, "test", { System.nanoTime() / 1_000_000 }, { now }).use { node ->
            node.configure(MqttConfiguration("unsupported://broker", "test", 1, 0))
            for (n in 1L..4_100L) node.offer(frame(n))
            val probe = node.probe()
            assertEquals(4_096, probe.queues.single().depth)
            assertEquals(4L, probe.dropped)
            assertEquals(4_100L, probe.accepted)
            node.configure(null)
            assertEquals(4_100L, node.state().dropped)
            assertEquals(0L, node.state().queued)
        }
    }

    /**
     * Frames taken from the queue must be accounted exactly once: every offered frame is published
     * or dropped, and the gauge returns to zero. Producers mix bursts with paced arrivals so frames
     * land at every phase of the worker's poll window, including its timeout boundary.
     */
    @Test
    fun queueAccountingStaysExactUnderConcurrentOffers() = runBlocking {
        val broker = FakeBroker()
        try {
            MqttPublisherNode(this, "test", { System.nanoTime() / 1_000_000 }, { now }).use { node ->
                node.configure(MqttConfiguration("mqtt://127.0.0.1:${broker.port}", "test", 16, 40))
                withTimeout(3_000) { node.broker.first { it.phase == BrokerPhase.Connected } }
                val offers = 30_000
                val producers = (1..3).map { n ->
                    Thread({
                        repeat(offers / 3) { i ->
                            node.offer(frame(n * 10_000L + i))
                            if (i % 53 == 0) Thread.sleep(1)
                        }
                    }, "offer-$n").apply { isDaemon = true }.also { it.start() }
                }
                producers.forEach { it.join(30_000) }
                assertTrue("frames were never all accounted: ${node.state()}",
                    awaitUntil(10_000) { node.state().published + node.state().dropped >= offers })
                val state = node.state()
                val probe = node.probe()
                assertTrue(state.published > 0)
                assertEquals(offers.toLong(), state.published + state.dropped)
                assertEquals(0, probe.queues.single().depth)
                assertEquals(0L, state.queued)
            }
        } finally {
            broker.close()
        }
    }

    /** Answers CONNECT, records every packet-topic PUBLISH it sees. */
    private class FakeBroker : AutoCloseable {
        private val server = ServerSocket(0)
        val packets = ConcurrentLinkedQueue<String>()
        val port get() = server.localPort

        init {
            // The listen backlog accepts the client before accept() is reached, so nothing here waits.
            Thread({ runCatching { serve() } }, "fake-broker").apply { isDaemon = true }.start()
        }

        private fun serve() {
            server.use { listening ->
                listening.accept().use { socket ->
                    val input = DataInputStream(socket.getInputStream())
                    val out = socket.getOutputStream()
                    while (true) {
                        val header = input.read()
                        if (header == -1) break
                        var multiplier = 1
                        var remaining = 0
                        while (true) {
                            val byte = input.read()
                            if (byte == -1) return
                            remaining += (byte and 127) * multiplier
                            multiplier *= 128
                            if (byte and 128 == 0) break
                        }
                        val body = ByteArray(remaining)
                        input.readFully(body)
                        when (header and 0xF0) {
                            0x10 -> {
                                out.write(byteArrayOf(0x20, 0x02, 0x00, 0x00))
                                out.flush()
                            }
                            // PUBLISH: two byte topic length, the topic, then the payload.
                            0x30 -> {
                                val length = ((body[0].toInt() and 0xFF) shl 8) or (body[1].toInt() and 0xFF)
                                if (String(body, 2, length) == "its/test/packet") {
                                    packets += String(body, 2 + length, body.size - 2 - length)
                                }
                            }
                        }
                    }
                }
            }
        }

        override fun close() {
            runCatching { server.close() }
        }
    }

    private fun awaitUntil(timeoutMs: Long = 5_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(20)
        }
        return condition()
    }
}
