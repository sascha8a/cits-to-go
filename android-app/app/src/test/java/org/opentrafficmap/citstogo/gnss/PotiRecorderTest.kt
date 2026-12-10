package org.opentrafficmap.citstogo.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PotiRecorderTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun writesTheHeaderAndEveryLineInOrderAndCountsThem() {
        val file = folder.newFile("rec.log")
        val recorder = PotiRecorder(file, PotiLog.HEADER)
        val measurements = listOf(
            GnssFixtures.sample(1.0, 1.0, 2.0, 3f, 10f),
            ImuSample(5L, 0.1f, 0.2f, 0.3f),
            HeadingSample(6L, 45f, 10f),
        )
        measurements.forEach { recorder.record(PotiLog.format(it)) }
        recorder.close()

        val lines = file.readLines()
        assertEquals(PotiLog.HEADER, lines.first())
        assertEquals(measurements, PotiLog.parseAll(lines.asSequence()))
        assertEquals(4L, recorder.info().lines)
        assertEquals(file.length(), recorder.info().bytes)
        assertEquals(0L, recorder.info().dropped)
    }

    @Test
    fun linesAfterCloseAreIgnored() {
        val file = folder.newFile("closed.log")
        val recorder = PotiRecorder(file, PotiLog.HEADER)
        recorder.close()
        recorder.record("late")
        assertEquals(listOf(PotiLog.HEADER), file.readLines())
        assertTrue(recorder.info().dropped == 0L)
    }
}
