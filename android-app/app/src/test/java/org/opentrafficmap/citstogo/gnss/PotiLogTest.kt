package org.opentrafficmap.citstogo.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PotiLogTest {
    @Test
    fun everyMeasurementRoundTrips() {
        val measurements = listOf(
            GnssFixtures.sample(1.0, 3.0, 4.0, 5f, 90f, 4f).copy(fixType = FixType.RtkFixed),
            ImuSample(123L, 0.25f, -0.5f, null),
            HeadingSample(456L, 271.5f, 12f),
            SatelliteSample(789L, SatelliteSummary(20, 12, 31.5f, true)),
        )
        measurements.forEach { assertEquals(it, PotiLog.parse(PotiLog.format(it))) }
    }

    @Test
    fun linesOfTheDebugLogStillParse() {
        val sample = GnssFixtures.sample(2.0, 1.0, 1.0)
        val old = "12-09 10:00:00.000 FINE Gnss: ${sample.toLogLine()} smoothing=true"
        assertEquals(sample, PotiLog.parse(old))
    }

    @Test
    fun otherLinesAreSkipped() {
        assertNull(PotiLog.parse(PotiLog.HEADER + " start=2026-12-09"))
        assertNull(PotiLog.parse("EST elapsed=1 lat=48.0"))
        assertNull(PotiLog.parse("IMU elapsed=notanumber"))
        assertEquals(2, PotiLog.parseAll(sequenceOf("POTI 2", "IMU elapsed=1 yaw=0.1 ae=null an=null", "x", "HDG elapsed=2 az=10.0 acc=null")).size)
    }
}
