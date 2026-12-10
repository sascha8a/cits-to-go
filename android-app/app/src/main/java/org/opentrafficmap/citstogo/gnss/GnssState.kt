package org.opentrafficmap.citstogo.gnss

import kotlinx.coroutines.flow.StateFlow
import org.opentrafficmap.citstogo.data.NodePhase
import org.opentrafficmap.citstogo.data.NodeStatus

enum class LocationPermission { None, Approximate, Precise }

enum class GnssFixStatus(override val status: NodeStatus) : NodePhase {
    /** Nothing asks for the position. */
    Idle(NodeStatus.Idle),
    NoPermission(NodeStatus.Failed),
    LocationOff(NodeStatus.Failed),
    Searching(NodeStatus.Starting),
    Fixed(NodeStatus.Running),
    /** There was a fix, but none recently. */
    Stale(NodeStatus.Degraded),
}

data class GnssState(
    val status: GnssFixStatus = GnssFixStatus.Idle,
    val permission: LocationPermission = LocationPermission.None,
    val estimate: GnssEstimate? = null,
    val lastSample: GnssSample? = null,
    val satellites: SatelliteSummary? = null,
    val providers: List<GnssProvider> = emptyList(),
    val smoothing: Boolean = true,
    val samples: Long = 0,
    /** Samples the estimator did not use: outliers, and network fixes while there are better ones. */
    val rejected: Long = 0,
    val filter: FilterKind = FilterKind.ConstantVelocity,
    /** A recording is being played into the node instead of live sensors; nothing of it may be transmitted. */
    val replaying: Boolean = false,
    val recording: RecordingInfo? = null,
    /** Only with the debug menu enabled. */
    val debug: PotiDebug? = null,
)

private const val MAX_TRANSMIT_AGE_MS = 5_000L

/**
 * The position to transmit now, or null when none may be: it must come from a precise permission, be measured within
 * the last 5 s and not be a mock location or a replay.
 */
fun GnssState.transmittable(nowElapsedNanos: Long): GnssEstimate? = estimate
    ?.takeIf { permission == LocationPermission.Precise && !replaying && !it.mock && it.ageMs(nowElapsedNanos) in -1_000L..MAX_TRANSMIT_AGE_MS }
    ?.predictAt(nowElapsedNanos)

/** The node as its consumers see it; they take a lease for as long as they need positions. */
interface PositionFeed {
    val state: StateFlow<GnssState>

    fun permission(): LocationPermission

    /** Positions at least every [intervalMs] until the returned handle is closed. */
    fun acquire(intervalMs: Long): AutoCloseable

    /** Ends a running raw-data recording, if the feed makes any. */
    fun stopRecording() {}

    /** Declares that the user is looking at the phone for its heading, until the returned handle is closed. */
    fun viewing(): AutoCloseable = AutoCloseable {}
}
