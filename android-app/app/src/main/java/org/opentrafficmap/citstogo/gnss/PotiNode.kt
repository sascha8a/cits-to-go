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
import org.opentrafficmap.citstogo.data.PhonePlacement
import org.opentrafficmap.citstogo.data.UiPreferences
import org.opentrafficmap.citstogo.srem.SremProfile
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Logger

/**
 * The PoTi (position and timing) node, the single source of truth for position. It takes fixes from a
 * [LocationSource] and, for the EKF, inertial and compass samples from a [MotionSource]; a [PositionFilter] turns
 * them into the estimate published on [state]. It subscribes while at least one lease is open, at the shortest
 * requested interval. A recording can be played into it instead of the live sources. Everything but [state],
 * [permission] and [acquire] is confined to its own thread.
 */
internal class PotiNode(
    context: Context,
    preferences: StateFlow<UiPreferences>,
    private val recordingDir: File,
    /** Build the sources on the node's thread; tests and tools substitute their own. */
    locationSourceFactory: (Context, Handler) -> LocationSource = ::AndroidLocationSource,
    motionSourceFactory: (Context, Handler) -> MotionSource = ::AndroidMotionSource,
    private val elapsedNanos: () -> Long = SystemClock::elapsedRealtimeNanos,
    private val wallMs: () -> Long = System::currentTimeMillis,
) : PositionFeed {
    private val logger = Logger.getLogger("org.opentrafficmap.citstogo.Gnss")
    private val handler = Handler(HandlerThread("gnss").apply { start() }.looper)
    private val source = locationSourceFactory(context.applicationContext, handler)
    private val motion = motionSourceFactory(context.applicationContext, handler)
    private val mutableState = MutableStateFlow(GnssState())
    override val state: StateFlow<GnssState> = mutableState.asStateFlow()

    private var filter: PositionFilter = ConstantVelocityFilter()
    private var options = PotiDebugOptions()
    private var processNoise = GnssEstimator.DEFAULT_PROCESS_NOISE
    private var debugLog = false
    private val trail = DebugTrail()

    private val leases = mutableListOf<Lease>()
    private var subscribedIntervalMs: Long? = null
    private var motionRunning = false

    private var recorder: PotiRecorder? = null
    private var recordingLease: Lease? = null
    private var player: ReplayPlayer? = null
    private var replayNow: Long? = null

    private var mounted = false
    private var viewers = 0
    private var context: ContextSample? = null

    private var imuCount = 0L
    private var imuCountAtLastTick = 0L
    private var imuRateHz = 0
    private var lastAdvanceNanos = 0L

    private class Lease(val intervalMs: Long, private val release: (Lease) -> Unit) : AutoCloseable {
        override fun close() = release(this)
    }

    private data class Config(
        val smoothing: Boolean,
        val profile: SremProfile,
        val debugMenu: Boolean,
        val options: PotiDebugOptions,
        val mounted: Boolean,
    )

    override fun permission(): LocationPermission = source.permission()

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

    override fun viewing(): AutoCloseable {
        handler.post {
            viewers++
            publishContext()
        }
        val closed = AtomicBoolean()
        return AutoCloseable {
            if (closed.compareAndSet(false, true)) handler.post {
                viewers--
                publishContext()
            }
        }
    }

    /** Tells the filter, and a recording, how the phone is used; a replay brings its own. */
    private fun publishContext(force: Boolean = false) {
        if (replayNow != null) return
        val viewing = viewers > 0
        val last = context
        if (!force && last != null && last.mounted == mounted && last.viewing == viewing) return
        val sample = ContextSample(now(), mounted, viewing)
        context = sample
        dispatch(sample)
    }

    /** Call when the permission may have changed. */
    fun refresh() {
        handler.post(::reconcile)
    }

    // ---- recording and replay ----

    /** Starts writing everything the node receives to a new file; the node stays active while it does. */
    fun startRecording() = handler.post(::startRecordingNow)

    override fun stopRecording() {
        handler.post(::stopRecordingNow)
    }

    /** The newest recording, which [replay] and the export use. */
    fun latestRecording(): File? =
        recordingDir.listFiles { file -> file.name.startsWith(RECORDING_PREFIX) }?.maxByOrNull { it.lastModified() }

    /** Plays [measurements] into the filter at [speed] times real time, in place of the live sensors. */
    fun replay(measurements: List<PositionMeasurement>, speed: Double) = handler.post { startReplayNow(measurements, speed) }

    fun stopReplay() = handler.post(::stopReplayNow)

    private fun startRecordingNow() {
        if (recorder != null || player != null) return
        recordingDir.mkdirs()
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC).format(Instant.ofEpochMilli(wallMs()))
        val file = File(recordingDir, "$RECORDING_PREFIX$stamp.log")
        recorder = try {
            PotiRecorder(
                file,
                "${PotiLog.HEADER} start=${Instant.ofEpochMilli(wallMs())} elapsed=${now()} filter=${filter.kind} ${options.encode()}",
            )
        } catch (e: java.io.IOException) {
            logger.warning("Could not record to $file: ${e.message}")
            return
        }
        recordingLease = Lease(RECORDING_INTERVAL_MS) { released ->
            handler.post { if (leases.remove(released)) reconcile() }
        }.also { leases += it }
        reconcile()
        publishContext(force = true)
        mutableState.value = mutableState.value.copy(recording = recorder?.info())
    }

    private fun stopRecordingNow() {
        recorder?.close()
        recorder = null
        recordingLease?.let { leases.remove(it) }
        recordingLease = null
        mutableState.value = mutableState.value.copy(recording = null)
        reconcile()
    }

    private fun startReplayNow(measurements: List<PositionMeasurement>, speed: Double) {
        if (measurements.isEmpty()) return
        stopRecordingNow()
        player?.stop()
        source.stop()
        stopMotion()
        subscribedIntervalMs = null
        handler.removeCallbacks(watchdog)
        filter.reset()
        trail.clear()
        replayNow = measurements.minOf { it.elapsedNanos }
        mutableState.value = GnssState(
            status = GnssFixStatus.Searching,
            permission = LocationPermission.Precise,
            smoothing = filter.kind != FilterKind.Raw,
            filter = filter.kind,
            replaying = true,
        )
        player = ReplayPlayer(measurements, { delay, task -> handler.postDelayed(task, delay) }, speed.coerceAtLeast(MIN_REPLAY_SPEED)) {
            stopReplayNow()
        }.also { it.start(::dispatch) }
        watchdog.run()
    }

    private fun stopReplayNow() {
        if (player == null && replayNow == null) return
        player?.stop()
        player = null
        replayNow = null
        filter.reset()
        trail.clear()
        subscribedIntervalMs = null
        mutableState.value = GnssState(smoothing = filter.kind != FilterKind.Raw, filter = filter.kind)
        publishContext(force = true)
        reconcile()
    }

    // ---- configuration ----

    private fun configure(config: Config) {
        debugLog = config.debugMenu
        val effective = if (config.debugMenu) config.options else PotiDebugOptions()
        val kind = if (config.smoothing) effective.filter else FilterKind.Raw
        processNoise = when (config.profile) {
            SremProfile.PEDESTRIAN -> 0.5
            SremProfile.TRAM -> 1.0
            SremProfile.BICYCLE -> 1.5
            else -> GnssEstimator.DEFAULT_PROCESS_NOISE
        }
        val changed = effective != options
        options = effective
        val replaced = kind != filter.kind
        if (replaced) {
            filter = when (kind) {
                FilterKind.Raw -> ConstantVelocityFilter(smoothing = false)
                FilterKind.ConstantVelocity -> ConstantVelocityFilter()
                FilterKind.Ekf -> EkfFilter()
            }
        }
        filter.configure(effective.filterOptions(processNoise))
        mounted = config.mounted
        publishContext(force = replaced)
        if (changed && recorder != null) recorder?.record("OPT elapsed=${now()} filter=$kind ${effective.encode()}")
        val current = mutableState.value
        if (replaced) {
            trail.clear()
            val estimate = current.lastSample?.let { filter.onFix(it, current.satellites).estimate }
            mutableState.value = current.copy(
                smoothing = kind != FilterKind.Raw,
                filter = kind,
                estimate = estimate,
                debug = null,
            )
        }
        if (!debugLog && mutableState.value.debug != null) mutableState.value = mutableState.value.copy(debug = null)
        reconcile()
    }

    // ---- sources ----

    private fun reconcile() {
        if (player != null) return
        val permission = source.permission()
        val wanted = leases.minOfOrNull { it.intervalMs }
        if (wanted == null || permission == LocationPermission.None) {
            if (subscribedIntervalMs != null) recorder?.record("SRC elapsed=${now()} event=stop")
            source.stop()
            stopMotion()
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
            // Only a permission change needs a fresh subscription; a new interval is changed in place.
            if (permission != mutableState.value.permission) source.stop()
            subscribedIntervalMs = wanted
            mutableState.value = mutableState.value.copy(permission = permission)
            val providers = source.start(wanted, ::dispatch) { dispatch(SatelliteSample(now(), it)) }
            if (providers.isEmpty()) subscribedIntervalMs = null
            recorder?.record("SRC elapsed=${now()} event=start interval=$wanted providers=${providers.joinToString(",")}")
            mutableState.value = mutableState.value.copy(providers = providers)
        }
        val wantMotion = options.needsMotion && filter.kind == FilterKind.Ekf && motion.available()
        if (wantMotion && !motionRunning) {
            motion.start(::dispatch, ::dispatch)
            motionRunning = true
        } else if (!wantMotion) {
            stopMotion()
        }
        handler.removeCallbacks(watchdog)
        watchdog.run()
    }

    private fun stopMotion() {
        if (motionRunning) motion.stop()
        motionRunning = false
    }

    private fun dispatch(m: PositionMeasurement) {
        val replaying = replayNow != null
        if (replaying) replayNow = m.elapsedNanos else recorder?.record(PotiLog.format(m))
        when (m) {
            // Replayed fixes are mock fixes, so that nothing replayed can be transmitted.
            is GnssSample -> onSample(if (replaying) m.copy(mock = true) else m, usable = options.accepts(m))
            is ImuSample -> onImu(m)
            is HeadingSample -> filter.onHeading(m)
            is ContextSample -> filter.onContext(m)
            is SatelliteSample -> mutableState.value = mutableState.value.copy(satellites = m.summary)
        }
    }

    /** [usable] is false for fixes a debug option excludes; they are counted but never reach the filter. */
    private fun onSample(sample: GnssSample, usable: Boolean) {
        if (debugLog) logger.fine("${sample.toLogLine()} filter=${filter.kind}")
        val current = mutableState.value
        val result = if (usable) filter.onFix(sample, current.satellites) else FixResult(null, null)
        val estimate = result.estimate
        if (replayNow == null) recorder?.record(estimateLine(sample, result))
        mutableState.value = current.copy(
            estimate = estimate ?: current.estimate,
            lastSample = if (estimate != null) sample else current.lastSample,
            samples = current.samples + 1,
            rejected = current.rejected + if (estimate == null) 1 else 0,
            debug = if (debugLog) debugOf(sample, result, estimate ?: current.estimate) else null,
        ).withStatus()
    }

    private fun onImu(sample: ImuSample) {
        filter.onImu(sample)
        imuCount++
        if (filter.kind != FilterKind.Ekf || sample.elapsedNanos - lastAdvanceNanos < ADVANCE_INTERVAL_NANOS) return
        lastAdvanceNanos = sample.elapsedNanos
        val current = mutableState.value
        if (current.estimate == null) return
        val advanced = filter.advance(sample.elapsedNanos) ?: return
        mutableState.value = current.copy(
            estimate = advanced,
            debug = if (debugLog) current.debug?.let { debugWith(advanced) } else null,
        ).withStatus()
    }

    private fun estimateLine(sample: GnssSample, result: FixResult): String {
        val e = result.estimate
        return if (e == null) {
            "EST elapsed=${sample.elapsedNanos} accepted=false nis=${result.nis}"
        } else {
            "EST elapsed=${sample.elapsedNanos} accepted=true lat=${e.latitude} lon=${e.longitude} sigma=${e.horizontalSigmaM} " +
                "speed=${e.speedMps} heading=${e.headingDeg} hsig=${e.headingSigmaDeg} nis=${result.nis}"
        }
    }

    /** What the filter and the node think right now, once a second, so that gaps and heading decisions show up. */
    private fun stateLine(state: GnssState): String {
        val d = filter.diagnostics
        val e = state.estimate
        val c = d.positionCovariance
        return "STATE elapsed=${now()} status=${state.status} motion=$motionRunning heading=${e?.headingDeg} " +
            "hsig=${e?.headingSigmaDeg} v=${e?.speedMps} yaw=${d.deviceYawDeg} m=${d.misalignmentDeg} " +
            "msig=${d.misalignmentSigmaDeg} bias=${d.gyroBiasDegPerS} walk=${d.walking} steps=${d.stepRateHz} " +
            "poses=${d.poseChanges} cee=${c?.eastEast} cnn=${c?.northNorth} cen=${c?.eastNorth}"
    }

    private fun debugOf(sample: GnssSample, result: FixResult, shown: GnssEstimate?): PotiDebug {
        val raw = DebugPose(
            id = if (sample.provider.precise) DebugPoseId.RawFix else DebugPoseId.NetworkFix,
            latitude = sample.latitude,
            longitude = sample.longitude,
            sigmaM = sample.horizontalAccuracyM?.takeIf { it > 0f }?.let { Confidence.sigmaFromRadius68(it.toDouble()) },
            headingDeg = sample.bearingDeg?.toDouble(),
            elapsedNanos = sample.elapsedNanos,
            headingSigmaDeg = sample.bearingAccuracyDeg?.toDouble(),
        )
        trail.add(raw)
        if (result.estimate == null) trail.add(raw.copy(id = DebugPoseId.Rejected))
        shown?.let { trail.add(filteredPose(it)) }
        return trail.snapshot(filter.diagnostics, imuRateHz)
    }

    private fun debugWith(estimate: GnssEstimate): PotiDebug {
        trail.add(filteredPose(estimate), inTrail = false)
        return trail.snapshot(filter.diagnostics, imuRateHz)
    }

    private fun filteredPose(e: GnssEstimate) = DebugPose(
        id = DebugPoseId.Filtered,
        latitude = e.latitude,
        longitude = e.longitude,
        sigmaM = e.horizontalSigmaM,
        headingDeg = e.headingDeg,
        elapsedNanos = e.elapsedNanos,
        headingSigmaDeg = e.headingSigmaDeg,
        covariance = filter.diagnostics.positionCovariance,
    )

    /** Notices fixes stopping and location being switched off, neither of which delivers a sample. */
    private val watchdog = object : Runnable {
        override fun run() {
            imuRateHz = (imuCount - imuCountAtLastTick).toInt()
            imuCountAtLastTick = imuCount
            val current = mutableState.value
            mutableState.value = current.copy(
                recording = recorder?.info() ?: current.recording,
                debug = if (debugLog) current.debug?.copy(diagnostics = filter.diagnostics, imuRateHz = imuRateHz) else null,
            ).withStatus()
            if (replayNow == null) recorder?.let {
                it.record(stateLine(mutableState.value))
            }
            handler.postDelayed(this, WATCHDOG_MS)
        }
    }

    private fun now() = replayNow ?: elapsedNanos()

    private fun GnssState.withStatus(): GnssState {
        val current = estimate
        return copy(
            status = when {
                subscribedIntervalMs == null && !replaying && leases.isEmpty() -> GnssFixStatus.Idle
                !replaying && !source.locationEnabled() -> GnssFixStatus.LocationOff
                current == null -> GnssFixStatus.Searching
                current.ageMs(now()) > STALE_AFTER_MS -> GnssFixStatus.Stale
                else -> GnssFixStatus.Fixed
            },
        )
    }

    // Last, so that everything above is initialised before the first configuration runs on the node's thread.
    init {
        CoroutineScope(SupervisorJob() + handler.asCoroutineDispatcher()).launch {
            preferences
                .map {
                    Config(
                        it.smoothPosition, it.vehicleProfile, it.debugMenuEnabled, it.potiDebug,
                        it.effectivePlacement == PhonePlacement.Mounted,
                    )
                }
                .distinctUntilChanged()
                .collect(::configure)
        }
    }

    private companion object {
        const val WATCHDOG_MS = 1_000L
        const val STALE_AFTER_MS = 5_000L
        const val ADVANCE_INTERVAL_NANOS = 100_000_000L
        const val RECORDING_INTERVAL_MS = 1_000L
        const val RECORDING_PREFIX = "poti-"
        const val MIN_REPLAY_SPEED = 0.1
    }
}
