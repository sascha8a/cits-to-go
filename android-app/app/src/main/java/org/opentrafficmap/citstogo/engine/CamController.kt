package org.opentrafficmap.citstogo.engine

import android.os.Handler
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.opentrafficmap.citstogo.gnss.GnssEstimate
import org.opentrafficmap.citstogo.gnss.LocationPermission
import org.opentrafficmap.citstogo.gnss.PositionFeed
import org.opentrafficmap.citstogo.gnss.distanceTo
import org.opentrafficmap.citstogo.gnss.transmittable
import org.opentrafficmap.citstogo.cam.*
import org.opentrafficmap.citstogo.protocol.StationType
import org.opentrafficmap.citstogo.data.AppSettings
import org.opentrafficmap.citstogo.data.CamPhase
import org.opentrafficmap.citstogo.data.CamSettings

/** Coordinator-confined owner of CAM identity, position lease and scheduled sends. */
internal class CamController(
    private val positions: PositionFeed,
    private val handler: Handler,
    private val settings: AppSettings,
    private val connected: () -> Boolean,
    private val hasTxApproval: () -> Boolean,
    private val updateForeground: () -> Unit,
    private val transmit: (ByteArray) -> Boolean,
    private val publishStatus: (String) -> Unit,
    private val reportError: (String) -> Unit,
) {
    private var closed = false
    private val currentPhase = MutableStateFlow(CamPhase.Disabled)
    val phase = currentPhase.asStateFlow()
    private var stopObservingDebugMenu: (() -> Unit)? = null

    fun initialize() {
        baseCamIdentity = settings.camIdentity(::randomizedCamIdentity)
        identity = baseCamIdentity
        val saved = settings.cam()
        camStationType = settings.vehicleProfile.stationType
        camIntervalMs = saved.intervalMs
        camMacRandomizationEnabled = saved.randomize
        camRandomizationIntervalMs = saved.randomizationIntervalMs
        camVehicleDimensions = saved.dimensions
        stopObservingDebugMenu = settings.observeDebugMenuDisabled(::restoreStandardInterval)
    }
    fun stop() {
        currentPhase.value = CamPhase.Disabled
        handler.removeCallbacks(camBroadcaster)
        positionLease?.close()
        positionLease = null
        settings.saveCamEnabled(false)
    }
    fun close() {
        closed = true
        stop()
        stopObservingDebugMenu?.invoke()
    }
    private lateinit var baseCamIdentity: CamIdentity
    lateinit var identity: CamIdentity
        private set
    var sequenceCounters = ItsG5FrameBuilder.SequenceCounters.randomized()
        private set
    private var positionLease: AutoCloseable? = null
    val enabled get() = phase.value != CamPhase.Disabled
    private var camStationType = StationType.PEDESTRIAN
    private var camIntervalMs = CamInterval.DEFAULT_MS
    private var camMacRandomizationEnabled = true
    private var camRandomizationIntervalMs = CamSettings.DEFAULT_RANDOMIZATION_MS
    private var camVehicleDimensions = VehicleDimensions.UNAVAILABLE
    private var lastCamIdentityRotationElapsedMs = 0L
    private var lastCamGeneratedElapsedMs = 0L
    private var lastCamPosition: GnssEstimate? = null

    private val camBroadcaster = object : Runnable {
        override fun run() {
            if (!enabled) return
            val elapsedMs = SystemClock.elapsedRealtime()
            rotateCamIdentityIfDue(elapsedMs)
            // Predicted to now, so that position and generation time describe the same instant.
            val position = positions.state.value.transmittable(SystemClock.elapsedRealtimeNanos())
            if (position == null) {
                currentPhase.compareAndSet(CamPhase.Broadcasting, CamPhase.AwaitingLocation)
                handler.postDelayed(this, camTriggerCheckMs)
                return
            }
            currentPhase.compareAndSet(CamPhase.AwaitingLocation, CamPhase.Broadcasting)
            if (!camGenerationDue(elapsedMs, position)) {
                handler.postDelayed(this, camTriggerCheckMs)
                return
            }
            val packet = ItsG5FrameBuilder.camFrame(
                identity,
                camStationType,
                CamPosition.from(position),
                position.utcMs,
                sequenceCounters,
                camVehicleDimensions,
            )
            if (transmit(packet)) {
                lastCamGeneratedElapsedMs = elapsedMs
                lastCamPosition = position
            }
            handler.postDelayed(this, camTriggerCheckMs)
        }
    }

    /** Scheduler tick; scales with the interval so stress-test rates above 10 Hz are reachable. */
    private val camTriggerCheckMs: Long get() = CamInterval.triggerCheckMs(camIntervalMs)

    /** Clamps the interval back into the standard range when the debug menu is disabled. */
    private fun restoreStandardInterval() {
        handler.post {
            if (closed) return@post
            val standard = CamInterval.clamp(camIntervalMs, stressTestEnabled = false)
            if (standard != camIntervalMs) {
                camIntervalMs = standard
                settings.saveCamInterval(standard)
                if (enabled) publishStatus("CAM interval back to the standard $standard ms")
            }
        }
    }

    /**
     * Privacy mode: periodically rotates MAC address, station ID and sequence counters. The first CAM
     * after enabling already uses a rotated identity, so the stored one is never sent.
     */
    private fun rotateCamIdentityIfDue(nowElapsedMs: Long) {
        if (!camMacRandomizationEnabled) return
        if (lastCamIdentityRotationElapsedMs != 0L &&
            nowElapsedMs - lastCamIdentityRotationElapsedMs < camRandomizationIntervalMs
        ) return
        identity = randomizedCamIdentity()
        sequenceCounters = ItsG5FrameBuilder.SequenceCounters.randomized()
        lastCamIdentityRotationElapsedMs = nowElapsedMs
        lastCamGeneratedElapsedMs = 0L
        lastCamPosition = null
        publishStatus("CAM identity randomized to ${formatMac(identity.macAddress)}")
    }

    private fun camGenerationDue(nowElapsedMs: Long, current: GnssEstimate): Boolean {
        val elapsed = nowElapsedMs - lastCamGeneratedElapsedMs
        if (lastCamGeneratedElapsedMs == 0L || elapsed >= camIntervalMs) return true
        if (elapsed < CamInterval.motionTriggerFloorMs(camIntervalMs)) return false
        val previous = lastCamPosition ?: return false
        if (previous.distanceTo(current) > 4.0) return true
        val speed = current.speedMps
        val previousSpeed = previous.speedMps
        if (speed != null && previousSpeed != null && kotlin.math.abs(previousSpeed - speed) > 0.5) return true
        val heading = current.headingDeg
        val previousHeading = previous.headingDeg
        if (heading != null && previousHeading != null) {
            val raw = kotlin.math.abs(previousHeading - heading).mod(360.0)
            if (minOf(raw, 360.0 - raw) > 4.0) return true
        }
        return false
    }

    fun configure(
        requested: Boolean,
        stationType: StationType,
        requestedIntervalMs: Int,
        randomizeIdentity: Boolean,
        requestedRandomizationIntervalMs: Int,
        dimensions: VehicleDimensions,
    ) {
        if (requested && !connected()) {
            reportError("CAM requires a connected receiver")
            return
        }
        if (requested && !hasTxApproval()) {
            stop()
            reportError("TX approval is required before CAM broadcast")
            return
        }
        camStationType = if (stationType in StationType.selectable) stationType else StationType.PEDESTRIAN
        // Re-check the debug menu here; the sub-standard range must not be reachable via a stale intent.
        camIntervalMs = CamInterval.clamp(requestedIntervalMs, settings.debugMenuEnabled)
        camMacRandomizationEnabled = randomizeIdentity
        camRandomizationIntervalMs = CamSettings.clampRandomizationInterval(requestedRandomizationIntervalMs)
        camVehicleDimensions = dimensions
        settings.saveCam(CamSettings(camIntervalMs, camMacRandomizationEnabled, camRandomizationIntervalMs, dimensions))
        handler.removeCallbacks(camBroadcaster)
        if (requested) {
            if (positions.permission() != LocationPermission.Precise) {
                stop()
                reportError("Precise location permission is required for CAM broadcast")
                return
            }
            if (positionLease == null) positionLease = positions.acquire(POSITION_INTERVAL_MS)
            currentPhase.value = CamPhase.AwaitingLocation
            try { updateForeground() } catch (e: Exception) {
                stop()
                reportError("CAM foreground permission unavailable: ${e.message}")
                return
            }
            lastCamGeneratedElapsedMs = 0
            lastCamPosition = null
            // A zero rotation stamp makes the first broadcaster tick start from a fresh identity.
            lastCamIdentityRotationElapsedMs = 0L
            if (!camMacRandomizationEnabled) identity = baseCamIdentity
            settings.saveCamEnabled(true)
            handler.post(camBroadcaster)
        } else {
            stop()
            runCatching { updateForeground() }
        }
        publishStatus(if (enabled) "CAM broadcast enabled" else "CAM broadcast disabled")
    }

    private fun formatMac(address: ByteArray): String =
        address.joinToString(":") { "%02x".format(it) }

    private companion object {
        const val POSITION_INTERVAL_MS = 100L
    }
}
