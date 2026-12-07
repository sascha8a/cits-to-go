package org.opentrafficmap.citstogo.gnss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.opentrafficmap.citstogo.gnss.GnssFixtures.sample

class GnssConfidenceTest {
    private val estimate = GnssEstimator().add(sample(0.0, speed = 5f, bearing = 0f))!!

    @Test
    fun convertsFrom68To95Percent() {
        // Two-dimensional for the position, one-dimensional for the rest.
        assertEquals(1.62, Confidence.radius95(Confidence.sigmaFromRadius68(1.0)), 0.01)
        assertEquals(1.96, Confidence.value95(1.0), 1e-9)
    }

    private fun state(estimate: GnssEstimate?, permission: LocationPermission = LocationPermission.Precise) =
        GnssState(permission = permission, estimate = estimate)

    @Test
    fun onlyARecentPreciseRealPositionMayBeTransmitted() {
        val now = estimate.elapsedNanos + 1_000_000_000L

        assertEquals(estimate.utcMs + 1_000, state(estimate).transmittable(now)!!.utcMs)
        assertNull(state(estimate).transmittable(estimate.elapsedNanos + 6_000_000_000L))
        assertNull(state(estimate.copy(mock = true)).transmittable(now))
        assertNull(state(estimate, LocationPermission.Approximate).transmittable(now))
        assertNull(state(null).transmittable(now))
    }
}
