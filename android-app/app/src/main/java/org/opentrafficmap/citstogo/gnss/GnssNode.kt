package org.opentrafficmap.citstogo.gnss

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.opentrafficmap.citstogo.data.UiPreferences
import org.opentrafficmap.citstogo.srem.SremProfile
import java.util.logging.Logger

/**
 * The single source of truth for position. It subscribes while at least one lease is open, at the shortest requested
 * interval, and publishes the estimate on [state]. Everything but [state], [permission] and [acquire] is confined to
 * its own thread.
 */
internal class GnssNode(context: Context, preferences: StateFlow<UiPreferences>) : PositionFeed {
    private val logger = Logger.getLogger("org.opentrafficmap.citstogo.Gnss")
    private val handler = Handler(HandlerThread("gnss").apply { start() }.looper)
    private val adapter = AndroidGnssAdapter(context.applicationContext, handler)
    private val estimator = GnssEstimator()
    private val mutableState = MutableStateFlow(GnssState())
    override val state: StateFlow<GnssState> = mutableState.asStateFlow()

    private val leases = mutableListOf<Lease>()
    private var subscribedIntervalMs: Long? = null
    private var debugLog = false

    private class Lease(val intervalMs: Long, private val release: (Lease) -> Unit) : AutoCloseable {
        override fun close() = release(this)
    }

    init {
        CoroutineScope(SupervisorJob() + handler.asCoroutineDispatcher()).launch {
            preferences
                .map { Triple(it.smoothPosition, it.vehicleProfile, it.debugMenuEnabled) }
                .distinctUntilChanged()
                .collect { (smoothing, profile, debug) -> configure(smoothing, profile, debug) }
        }
    }

    override fun permission(): LocationPermission = adapter.permission()

    override fun acquire(intervalMs: Long): AutoCloseable {
        val lease = Lease(intervalMs) { released ->
            handler.post { if (leases.remove(released)) reconcile() }
        }
        handler.post {
            leases += lease
            reconcile()
        }
        return lease
    }

    /** Call when the permission may have changed. */
    fun refresh() {
        handler.post(::reconcile)
    }

    private fun configure(smoothing: Boolean, profile: SremProfile, debug: Boolean) {
        debugLog = debug
        estimator.processNoise = when (profile) {
            SremProfile.PEDESTRIAN -> 0.5
            SremProfile.TRAM -> 1.0
            SremProfile.BICYCLE -> 1.5
            else -> GnssEstimator.DEFAULT_PROCESS_NOISE
        }
        if (estimator.smoothing != smoothing) {
            estimator.smoothing = smoothing
            val current = mutableState.value
            mutableState.value = current.copy(
                smoothing = smoothing,
                estimate = current.lastSample?.let { estimator.add(it, current.satellites) },
            )
        }
    }

    private fun reconcile() {
        val permission = adapter.permission()
        val wanted = leases.minOfOrNull { it.intervalMs }
        if (wanted == null || permission == LocationPermission.None) {
            adapter.stop()
            subscribedIntervalMs = null
            handler.removeCallbacks(watchdog)
            mutableState.value = mutableState.value.copy(
                status = if (wanted == null) GnssFixStatus.Idle else GnssFixStatus.NoPermission,
                permission = permission,
                satellites = null,
                providers = emptyList(),
            )
            return
        }
        // A permission upgrade needs a new subscription even at the same interval.
        if (wanted != subscribedIntervalMs || permission != mutableState.value.permission) {
            subscribedIntervalMs = wanted
            mutableState.value = mutableState.value.copy(permission = permission)
            val providers = adapter.start(wanted, ::onSample, ::onSatellites)
            if (providers.isEmpty()) subscribedIntervalMs = null
            mutableState.value = mutableState.value.copy(providers = providers)
        }
        handler.removeCallbacks(watchdog)
        watchdog.run()
    }

    private fun onSample(sample: GnssSample) {
        if (debugLog) logger.fine("${sample.toLogLine()} smoothing=${estimator.smoothing}")
        val current = mutableState.value
        val estimate = estimator.add(sample, current.satellites)
        mutableState.value = current.copy(
            estimate = estimate ?: current.estimate,
            lastSample = if (estimate != null) sample else current.lastSample,
            samples = current.samples + 1,
            rejected = current.rejected + if (estimate == null) 1 else 0,
        ).withStatus()
    }

    private fun onSatellites(satellites: SatelliteSummary) {
        mutableState.value = mutableState.value.copy(satellites = satellites)
    }

    /** Notices fixes stopping and location being switched off, neither of which delivers a sample. */
    private val watchdog = object : Runnable {
        override fun run() {
            mutableState.value = mutableState.value.withStatus()
            handler.postDelayed(this, WATCHDOG_MS)
        }
    }

    private fun GnssState.withStatus(): GnssState {
        val current = estimate
        return copy(
            status = when {
                subscribedIntervalMs == null && leases.isEmpty() -> GnssFixStatus.Idle
                !adapter.locationEnabled() -> GnssFixStatus.LocationOff
                current == null -> GnssFixStatus.Searching
                current.ageMs(SystemClock.elapsedRealtimeNanos()) > STALE_AFTER_MS -> GnssFixStatus.Stale
                else -> GnssFixStatus.Fixed
            },
        )
    }

    private companion object {
        const val WATCHDOG_MS = 1_000L
        const val STALE_AFTER_MS = 5_000L
    }
}
