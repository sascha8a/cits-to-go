package org.opentrafficmap.citstogo.gnss

/**
 * Where [PotiNode] gets fixes from: the platform location services, or a recording. Called only on the node's thread;
 * fixes and satellite summaries are delivered on that thread too.
 */
internal interface LocationSource {
    fun permission(): LocationPermission

    fun locationEnabled(): Boolean

    /**
     * Starts delivery and returns the providers that accepted. Called again while subscribed, it changes the interval
     * in place: fixes keep coming, and nothing already delivered is repeated.
     */
    fun start(intervalMs: Long, onSample: (GnssSample) -> Unit, onSatellites: (SatelliteSummary) -> Unit): List<GnssProvider>

    fun stop()
}
