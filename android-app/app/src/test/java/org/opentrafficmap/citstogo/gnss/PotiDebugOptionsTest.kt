package org.opentrafficmap.citstogo.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PotiDebugOptionsTest {
    @Test
    fun encodingRoundTrips() {
        val options = PotiDebugOptions(
            filter = FilterKind.Ekf, useGyro = false, useAccelerometer = true, useCompass = false, useGnssCourse = false,
            useGnssSpeed = false, gateEnabled = false, gateScale = 2.5, acceptFused = false, acceptGnss = false,
            acceptNetwork = false, acceptMock = false,
        )
        assertEquals(options, PotiDebugOptions.decode(options.encode()))
    }

    @Test
    fun missingOrBrokenValuesKeepTheDefaults() {
        assertEquals(PotiDebugOptions(), PotiDebugOptions.decode(null))
        assertEquals(PotiDebugOptions(), PotiDebugOptions.decode("garbage;gyro=maybe;filter=Raw;gateScale=x"))
        assertEquals(PotiDebugOptions.MAX_GATE_SCALE, PotiDebugOptions.decode("gateScale=100").gateScale, 0.0)
    }

    @Test
    fun providerAndMockSwitchesFilterFixes() {
        val fused = GnssFixtures.sample(0.0)
        val network = GnssFixtures.sample(0.0, provider = GnssProvider.Network)
        val mock = GnssFixtures.sample(0.0, mock = true)
        val options = PotiDebugOptions(acceptNetwork = false, acceptMock = false)
        assertTrue(options.accepts(fused))
        assertFalse(options.accepts(network))
        assertFalse(options.accepts(mock))
        assertFalse(PotiDebugOptions(acceptFused = false).accepts(fused))
    }

    @Test
    fun motionSensorsAreOnlyWantedByTheEkf() {
        assertFalse(PotiDebugOptions().needsMotion)
        assertTrue(PotiDebugOptions(filter = FilterKind.Ekf).needsMotion)
        assertFalse(PotiDebugOptions(filter = FilterKind.Ekf, useGyro = false, useCompass = false, useWalkingAxis = false).needsMotion)
    }
}
