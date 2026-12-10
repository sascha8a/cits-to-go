package org.opentrafficmap.citstogo.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A recorded drive, written as lines and played back, gives the filter exactly the estimates of the live run. */
class PotiReplayTest {
    private fun nanos(seconds: Double) = (seconds * 1e9).toLong() + 1_000_000_000L

    private fun drive(): List<PositionMeasurement> = buildList {
        for (t in 0..30) {
            add(GnssFixtures.sample(t.toDouble(), 8.0 * t, 0.0, 8f, 90f, 4f))
            for (k in 0 until 20) {
                val at = t + k * 0.05
                add(ImuSample(nanos(at), if (t > 20) 0.05f else 0f, null, null))
                if (k % 4 == 0) add(HeadingSample(nanos(at), 100f, 8f))
            }
        }
    }

    private fun run(measurements: List<PositionMeasurement>, options: FilterOptions = FilterOptions()): List<GnssEstimate> {
        val filter = EkfFilter().also { it.configure(options) }
        val estimates = mutableListOf<GnssEstimate>()
        measurements.sortedBy { it.elapsedNanos }.forEach { m ->
            when (m) {
                is GnssSample -> filter.onFix(m, null).estimate?.let(estimates::add)
                is ImuSample -> filter.onImu(m)
                is HeadingSample -> filter.onHeading(m)
                is ContextSample -> filter.onContext(m)
                is SatelliteSample -> Unit
            }
        }
        return estimates
    }

    @Test
    fun aRecordingReplaysToTheSameEstimates() {
        val live = drive()
        val lines = live.map(PotiLog::format)
        val recorded = PotiLog.parseAll(lines.asSequence())
        assertEquals(live, recorded)

        val played = mutableListOf<PositionMeasurement>()
        ReplayPlayer(recorded, { _, task -> task() }, speed = 10.0).start(played::add)

        assertEquals(run(live), run(played))
    }

    @Test
    fun anOptionChangesTheOutcomeOfTheSameRecording() {
        val measurements = drive()
        val with = run(measurements).last()
        val without = run(measurements, FilterOptions(useGyro = false)).last()
        assertTrue(with.yawRateDegPerS != null)
        assertTrue(without.yawRateDegPerS == null)
    }

    @Test
    fun playbackSpacingFollowsTheRecordingDividedBySpeed() {
        val delays = mutableListOf<Long>()
        val measurements = listOf(GnssFixtures.sample(0.0), GnssFixtures.sample(2.0), GnssFixtures.sample(3.0))
        var finished = false
        ReplayPlayer(measurements, { delay, task -> delays += delay; task() }, speed = 2.0) { finished = true }
            .start { }
        assertEquals(listOf(0L, 1_000L, 500L), delays)
        assertTrue(finished)
    }
}
