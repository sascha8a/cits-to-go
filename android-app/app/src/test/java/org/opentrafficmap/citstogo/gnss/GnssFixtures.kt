package org.opentrafficmap.citstogo.gnss

import kotlin.math.cos

internal object GnssFixtures {
    const val LAT = 48.2
    const val LON = 16.37

    /** A fix [eastM] and [northM] metres from the origin, [seconds] after the start. */
    fun sample(
        seconds: Double,
        eastM: Double = 0.0,
        northM: Double = 0.0,
        speed: Float? = null,
        bearing: Float? = null,
        accuracy: Float? = 5f,
        provider: GnssProvider = GnssProvider.Fused,
        mock: Boolean = false,
    ) = GnssSample(
        provider = provider,
        latitude = LAT + northM / METRES_PER_DEGREE,
        longitude = LON + eastM / (METRES_PER_DEGREE * cos(Math.toRadians(LAT))),
        horizontalAccuracyM = accuracy,
        speedMps = speed,
        speedAccuracyMps = speed?.let { 0.5f },
        bearingDeg = bearing,
        utcMs = 1_000_000L + (seconds * 1_000).toLong(),
        elapsedNanos = (seconds * 1e9).toLong() + 1_000_000_000L,
        mock = mock,
    )

    fun eastOf(estimate: GnssEstimate) = (estimate.longitude - LON) * METRES_PER_DEGREE * cos(Math.toRadians(LAT))

    fun northOf(estimate: GnssEstimate) = (estimate.latitude - LAT) * METRES_PER_DEGREE
}
