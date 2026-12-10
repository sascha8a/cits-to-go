package org.opentrafficmap.citstogo.gnss

import org.junit.Assert.assertEquals
import org.junit.Test

class ReplaySourceTest {
    private class Scheduler {
        val queue = ArrayDeque<Pair<Long, () -> Unit>>()
        val post: (Long, () -> Unit) -> Unit = { delay, task -> queue.addLast(delay to task) }
        fun runAll(): List<Long> {
            val delays = mutableListOf<Long>()
            while (queue.isNotEmpty()) queue.removeFirst().let { (delay, task) -> delays += delay; task() }
            return delays
        }
    }

    @Test
    fun deliversFixesInOrderWithRecordedSpacing() {
        val scheduler = Scheduler()
        val fixes = listOf(GnssFixtures.sample(2.5), GnssFixtures.sample(0.0), GnssFixtures.sample(1.0))
        val received = mutableListOf<GnssSample>()
        val source = ReplaySource(fixes, scheduler.post)

        source.start(100, received::add) {}
        val delays = scheduler.runAll()

        assertEquals(fixes.sortedBy { it.elapsedNanos }, received)
        assertEquals(listOf(0L, 1_000L, 1_500L), delays)
    }

    @Test
    fun stopCancelsTheRemainingFixes() {
        val scheduler = Scheduler()
        val received = mutableListOf<GnssSample>()
        val source = ReplaySource(listOf(GnssFixtures.sample(0.0), GnssFixtures.sample(1.0)), scheduler.post)

        source.start(100, { received += it; source.stop() }) {}
        scheduler.runAll()

        assertEquals(1, received.size)
    }

    @Test
    fun restartingReplaysFromTheBeginning() {
        val scheduler = Scheduler()
        val received = mutableListOf<GnssSample>()
        val source = ReplaySource(listOf(GnssFixtures.sample(0.0), GnssFixtures.sample(1.0)), scheduler.post)

        source.start(100, received::add) {}
        source.start(100, received::add) {}
        scheduler.runAll()

        assertEquals(2, received.size)
    }
}
