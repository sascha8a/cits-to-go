package org.opentrafficmap.citstogo.gnss

/**
 * A [LocationSource] that plays recorded fixes back with their original spacing. Fixes are always delivered at the
 * recorded spacing; the requested interval is ignored.
 */
internal class ReplaySource(
    private val samples: List<GnssSample>,
    private val post: (delayMs: Long, task: () -> Unit) -> Unit,
    private val permission: LocationPermission = LocationPermission.Precise,
) : LocationSource {
    private var player: ReplayPlayer? = null

    override fun permission() = permission

    override fun locationEnabled() = true

    override fun start(
        intervalMs: Long,
        onSample: (GnssSample) -> Unit,
        onSatellites: (SatelliteSummary) -> Unit,
    ): List<GnssProvider> {
        stop()
        player = ReplayPlayer(samples, post).also { it.start { m -> (m as? GnssSample)?.let(onSample) } }
        return samples.map { it.provider }.distinct()
    }

    override fun stop() {
        player?.stop()
        player = null
    }
}
