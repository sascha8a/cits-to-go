package org.opentrafficmap.citstogo.ui.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentrafficmap.citstogo.data.PipelineEdge
import org.opentrafficmap.citstogo.data.PipelineNodeId
import org.opentrafficmap.citstogo.data.PipelineNodeState
import org.opentrafficmap.citstogo.data.PipelineSnapshot
import org.opentrafficmap.citstogo.data.MessageCount
import org.opentrafficmap.citstogo.data.StageId
import org.opentrafficmap.citstogo.data.StageMetrics
import org.opentrafficmap.citstogo.protocol.ItsPacketType

class PipelineRateTrackerTest {
    private fun snapshot(atMs: Long, emitted: Long, dropped: Long = 0) = PipelineSnapshot(
        sampledAtElapsedMs = atMs,
        nodes = listOf(PipelineNodeState(PipelineNodeId.Graph, accepted = emitted, emitted = emitted, dropped = dropped)),
        edges = listOf(PipelineEdge(PipelineNodeId.Graph, PipelineNodeId.Observations, emitted)),
    )

    @Test fun firstSampleHasZeroRate() {
        val state = PipelineRateTracker().update(snapshot(1_000, 50), sessionActive = true)
        assertEquals(0.0, state.node(PipelineNodeId.Graph)!!.rates.outPerSecond, 0.0)
        assertTrue(state.sessionActive)
    }

    @Test fun ratesAcrossSnapshots() {
        val tracker = PipelineRateTracker()
        tracker.update(snapshot(1_000, 0), true)
        tracker.update(snapshot(1_500, 50, dropped = 1), true)
        val state = tracker.update(snapshot(2_000, 100, dropped = 2), true)
        val node = state.node(PipelineNodeId.Graph)!!
        assertEquals(100.0, node.rates.outPerSecond, 0.001)
        assertEquals(2.0, node.rates.dropsPerSecond, 0.001)
        assertEquals(100.0, state.edge(PipelineNodeId.Graph, PipelineNodeId.Observations)!!.perSecond, 0.001)
    }

    @Test fun windowForgetsOldSamples() {
        val tracker = PipelineRateTracker(windowMs = 1_000)
        tracker.update(snapshot(0, 0), true)
        tracker.update(snapshot(5_000, 1_000), true)
        tracker.update(snapshot(5_500, 1_000), true)
        val state = tracker.update(snapshot(6_000, 1_000), true)
        assertEquals(0.0, state.node(PipelineNodeId.Graph)!!.rates.outPerSecond, 0.001)
    }

    @Test fun counterResetDoesNotGoNegative() {
        val tracker = PipelineRateTracker()
        tracker.update(snapshot(1_000, 500), true)
        val reset = tracker.update(snapshot(1_500, 10), true)
        assertEquals(0.0, reset.node(PipelineNodeId.Graph)!!.rates.outPerSecond, 0.0)
        val after = tracker.update(snapshot(2_000, 60), true)
        assertEquals(100.0, after.node(PipelineNodeId.Graph)!!.rates.outPerSecond, 0.001)
    }

    @Test fun zeroTimeDeltaReplacesSampleWithoutDividingByZero() {
        val tracker = PipelineRateTracker()
        tracker.update(snapshot(1_000, 0), true)
        val state = tracker.update(snapshot(1_000, 10), true)
        assertEquals(0.0, state.node(PipelineNodeId.Graph)!!.rates.outPerSecond, 0.0)
    }

    @Test fun historySampledAtIntervalAndBounded() {
        val tracker = PipelineRateTracker(historyIntervalMs = 1_000, historySize = 3)
        var state = tracker.update(snapshot(0, 0), true)
        for (i in 1..10) state = tracker.update(snapshot(i * 500L, i * 50L), true)
        assertEquals(3, state.node(PipelineNodeId.Graph)!!.history.size)
    }

    private fun observations(atMs: Long, calls: Long, nanos: Long, worst: Long, failed: Long = 0, cams: Long = calls) = PipelineSnapshot(
        sampledAtElapsedMs = atMs,
        nodes = listOf(PipelineNodeState(PipelineNodeId.Observations,
            stages = listOf(StageMetrics(StageId.Decoder, processed = calls, failed = failed, totalNanos = nanos, maxNanos = worst)),
            messages = listOf(MessageCount(ItsPacketType.CAM, cams)))),
    )

    @Test fun stageAverageAndWorstOverWindow() {
        val tracker = PipelineRateTracker()
        tracker.update(observations(0, calls = 0, nanos = 0, worst = 0), true)
        tracker.update(observations(500, calls = 50, nanos = 500_000, worst = 40_000), true)
        val state = tracker.update(observations(1_000, calls = 100, nanos = 2_000_000, worst = 15_000, failed = 2), true)
        val stage = state.node(PipelineNodeId.Observations)!!.stages.single()
        assertEquals(100.0, stage.perSecond, 0.001)
        assertEquals(2_000_000 / 1_000.0 / 102, stage.averageMicros!!, 0.001)
        assertEquals(40.0, stage.worstMicros!!, 0.001)
        assertEquals(2L, stage.failed)
        val cam = state.node(PipelineNodeId.Observations)!!.messages.single()
        assertEquals(ItsPacketType.CAM, cam.type)
        assertEquals(100.0, cam.perSecond, 0.001)
    }

    @Test fun stageWithoutCallsHasNoTiming() {
        val tracker = PipelineRateTracker()
        tracker.update(observations(0, calls = 10, nanos = 1_000, worst = 0), true)
        val stage = tracker.update(observations(500, calls = 10, nanos = 1_000, worst = 0), true)
            .node(PipelineNodeId.Observations)!!.stages.single()
        assertEquals(null, stage.averageMicros)
        assertEquals(null, stage.worstMicros)
    }
}
