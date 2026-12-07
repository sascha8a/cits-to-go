package org.opentrafficmap.citstogo.cam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentrafficmap.citstogo.gnss.GnssEstimate
import org.opentrafficmap.citstogo.gnss.GnssProvider

class CamPositionTest {
    private val estimate = GnssEstimate(
        latitude = 48.20240366,
        longitude = 16.36917734,
        horizontalSigmaM = 2.0,
        altitudeM = 171.234,
        verticalSigmaM = 3.0,
        speedMps = 12.345,
        speedSigmaMps = 0.3,
        headingDeg = 135.54,
        headingSigmaDeg = 2.0,
        utcMs = 0,
        elapsedNanos = 0,
        fixElapsedNanos = 0,
        provider = GnssProvider.Fused,
    )

    @Test
    fun writesThe95PercentConfidences() {
        val position = CamPosition.from(estimate)

        assertEquals(482_024_037, position.latitude)
        assertEquals(163_691_773, position.longitude)
        assertEquals(490, position.semiMajorConfidenceCm)
        assertEquals(490, position.semiMinorConfidenceCm)
        assertTrue(position.positionAccurate)
        assertEquals(17_123, position.altitudeCm)
        assertEquals(9, position.altitudeConfidence)
        assertEquals(1_355, position.heading)
        assertEquals(40, position.headingConfidence)
        assertEquals(1_235, position.speedCms)
        assertEquals(59, position.speedConfidence)
    }

    @Test
    fun marksUnknownAndOutOfRangeValues() {
        val position = CamPosition.from(
            estimate.copy(
                horizontalSigmaM = 100.0, altitudeM = null, verticalSigmaM = null, speedMps = null,
                headingDeg = null,
            ),
        )

        assertEquals(4_094, position.semiMajorConfidenceCm)
        assertFalse(position.positionAccurate)
        assertEquals(800_001, position.altitudeCm)
        assertEquals(15, position.altitudeConfidence)
        assertEquals(3_601, position.heading)
        assertEquals(127, position.headingConfidence)
        assertEquals(16_383, position.speedCms)
        assertEquals(127, position.speedConfidence)
        assertEquals(126, CamPosition.from(estimate.copy(headingSigmaDeg = 30.0)).headingConfidence)
    }
}
