package org.opentrafficmap.citstogo.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentrafficmap.citstogo.data.MessageCount
import org.opentrafficmap.citstogo.data.StageId
import org.opentrafficmap.citstogo.protocol.ItsPacketType

class StageMeterTest {
    @Test fun recordsTotalsAndResetsWorstOnSample() {
        val meter = StageMeter(StageId.Decoder)
        meter.record(2_000, ok = true)
        meter.record(9_000, ok = true)
        meter.record(1_000, ok = false)
        val first = meter.sample()
        assertEquals(2L, first.processed)
        assertEquals(1L, first.failed)
        assertEquals(12_000L, first.totalNanos)
        assertEquals(9_000L, first.maxNanos)
        val second = meter.sample()
        assertEquals(0L, second.maxNanos)
        assertEquals(12_000L, second.totalNanos)
    }

    @Test fun measureCountsThrowingBlockAsFailedAndRethrows() {
        val meter = StageMeter(StageId.Map)
        assertEquals(7, meter.measure { 7 })
        val thrown = runCatching { meter.measure<Unit> { error("store broke") } }.exceptionOrNull()
        assertTrue(thrown is IllegalStateException)
        val sample = meter.sample()
        assertEquals(1L, sample.processed)
        assertEquals(1L, sample.failed)
    }

    @Test fun messagesSortedByCountThenTypeOrder() {
        val metrics = ObservationMetrics()
        repeat(3) { metrics.countMessage(ItsPacketType.CAM) }
        metrics.countMessage(null)
        metrics.countMessage(ItsPacketType.MAPEM)
        metrics.countMessage(ItsPacketType.DENM)
        assertEquals(
            listOf(MessageCount(ItsPacketType.CAM, 3), MessageCount(ItsPacketType.DENM, 1),
                MessageCount(ItsPacketType.MAPEM, 1), MessageCount(null, 1)),
            metrics.messages(),
        )
        assertEquals(StageId.entries, metrics.stages().map { it.id })
    }
}
