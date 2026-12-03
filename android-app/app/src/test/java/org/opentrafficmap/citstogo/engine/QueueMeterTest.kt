package org.opentrafficmap.citstogo.engine

import org.junit.Assert.assertEquals
import org.junit.Test
import org.opentrafficmap.citstogo.data.OverflowPolicy
import org.opentrafficmap.citstogo.data.QueueName

class QueueMeterTest {
    private fun meter() = QueueMeter(QueueName.RecorderChannel, 8, OverflowPolicy.DropNewest)

    @Test fun tracksDepthAndAccepted() {
        val meter = meter()
        repeat(3) { meter.enqueued() }
        meter.dequeued()
        val gauge = meter.sample()
        assertEquals(2, gauge.depth)
        assertEquals(8, gauge.capacity)
        assertEquals(3L, meter.accepted())
        assertEquals(OverflowPolicy.DropNewest, gauge.policy)
    }

    @Test fun highWaterKeepsBurstUntilSampledThenResetsToDepth() {
        val meter = meter()
        repeat(5) { meter.enqueued() }
        repeat(4) { meter.dequeued() }
        assertEquals(5, meter.sample().highWater)
        assertEquals(1, meter.sample().highWater)
    }

    @Test fun depthNeverGoesNegativeAndClearDiscardsInFlight() {
        val meter = meter()
        meter.dequeued()
        assertEquals(0, meter.sample().depth)
        repeat(2) { meter.enqueued() }
        meter.cleared()
        assertEquals(0, meter.sample().depth)
        assertEquals(2L, meter.accepted())
    }
}
