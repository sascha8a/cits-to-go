package org.opentrafficmap.citstogo.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.opentrafficmap.citstogo.gnss.GnssEstimate
import org.opentrafficmap.citstogo.gnss.GnssProvider

class DevicePositionTest {
    private val estimate = GnssEstimate(
        latitude = 48.2024036,
        longitude = 16.3691773,
        horizontalSigmaM = 2.0,
        speedMps = 1.4,
        headingDeg = 135.5,
        utcMs = 1_785_242_510_000L,
        elapsedNanos = 10_000_000_000L,
        fixElapsedNanos = 10_000_000_000L,
        provider = GnssProvider.Fused,
    )

    private fun project(estimate: GnssEstimate) =
        estimate.toDevicePosition(nowElapsedNanos = 12_000_000_000L, nowMs = 50_000L)

    @Test
    fun takesPositionAndHeadingAndDatesTheFixOnThePhoneClock() {
        val position = project(estimate)

        assertEquals(482_024_036, position.latitudeE7)
        assertEquals(163_691_773, position.longitudeE7)
        assertEquals(135.5f, position.headingDeg)
        assertEquals(48_000L, position.timeMs)
    }

    @Test
    fun aStandingPhoneKeepsTheHeadingButHasNoSpeed() {
        val position = project(estimate.copy(speedMps = 0.2))

        assertNull(position.speedMetersPerSecond)
        assertEquals(135.5f, position.headingDeg)
    }

    @Test
    fun northIsAHeadingAndNoneIsNone() {
        assertEquals(0f, project(estimate.copy(headingDeg = 0.0)).headingDeg)
        assertNull(project(estimate.copy(headingDeg = null)).headingDeg)
    }
}
