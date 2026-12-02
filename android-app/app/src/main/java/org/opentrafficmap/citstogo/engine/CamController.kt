package org.opentrafficmap.citstogo.engine

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.opentrafficmap.citstogo.cam.*
import org.opentrafficmap.citstogo.data.CamPhase
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_DEBUG_MENU_ENABLED
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_ENABLED
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_STATION_TYPE
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_INTERVAL_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_RANDOMIZE_MAC
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_RANDOMIZATION_INTERVAL_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_VEHICLE_LENGTH_DM
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_VEHICLE_WIDTH_DM
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_TRAILER
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_STATION_ID
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_MAC
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_SREM_PROFILE
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_VEHICLE_TYPE
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.DEFAULT_CAM_INTERVAL_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.DEFAULT_CAM_RANDOMIZATION_INTERVAL_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.MIN_CAM_RANDOMIZATION_INTERVAL_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.MAX_CAM_RANDOMIZATION_INTERVAL_MS

/** Coordinator-confined owner of CAM identity, location subscription and scheduled sends. */
internal class CamController(
    private val context: Context,
    private val handler: Handler,
    private val prefs: SharedPreferences,
    private val connected: () -> Boolean,
    private val hasTxApproval: () -> Boolean,
    private val updateForeground: () -> Unit,
    private val transmit: (ByteArray) -> Boolean,
    private val publishStatus: (String) -> Unit,
    private val reportError: (String) -> Unit,
) {
    private val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var closed = false
    private val currentPhase = MutableStateFlow(CamPhase.Disabled)
    val phase = currentPhase.asStateFlow()
    fun initialize() {
        baseCamIdentity = loadOrCreateCamIdentity()
        identity = baseCamIdentity
        loadCamSettings()
        prefs.registerOnSharedPreferenceChangeListener(camPrefsListener)
    }
    fun stop() {
        currentPhase.value = CamPhase.Disabled
        handler.removeCallbacks(camBroadcaster)
        stopLocationUpdates()
        prefs.edit().putBoolean(PREF_CAM_ENABLED, false).apply()
    }
    fun close() {
        closed = true
        stop()
        prefs.unregisterOnSharedPreferenceChangeListener(camPrefsListener)
    }
    private lateinit var baseCamIdentity: CamIdentity
    lateinit var identity: CamIdentity
        private set
    var sequenceCounters = ItsG5FrameBuilder.SequenceCounters.randomized()
        private set
    @Volatile private var lastLocation: Location? = null
    val enabled get() = phase.value != CamPhase.Disabled
    private var camStationType = StationType.PEDESTRIAN
    private var camIntervalMs = DEFAULT_CAM_INTERVAL_MS
    private var camMacRandomizationEnabled = true
    private var camRandomizationIntervalMs = DEFAULT_CAM_RANDOMIZATION_INTERVAL_MS
    private var camVehicleDimensions = VehicleDimensions.UNAVAILABLE
    private var lastCamIdentityRotationElapsedMs = 0L
    private var lastCamGeneratedElapsedMs = 0L
    private var lastCamLocation: Location? = null
    private val locationListener = LocationListener { location ->
        val previous = lastLocation
        if (previous == null || location.time >= previous.time ||
            (location.hasAccuracy() && (!previous.hasAccuracy() || location.accuracy < previous.accuracy))
        ) {
            lastLocation = location
        }
    }

    private val camBroadcaster = object : Runnable {
        override fun run() {
            if (!enabled) return
            val elapsedMs = SystemClock.elapsedRealtime()
            val wallClockMs = System.currentTimeMillis()
            rotateCamIdentityIfDue(elapsedMs)
            val sampledLocation = lastLocation?.takeIf {
                it.time in (wallClockMs - MAX_LOCATION_AGE_MS)..(wallClockMs + 1_000L)
            }
            if (sampledLocation == null) {
                currentPhase.compareAndSet(CamPhase.Broadcasting, CamPhase.AwaitingLocation)
                handler.postDelayed(this, camTriggerCheckMs)
                return
            }
            currentPhase.compareAndSet(CamPhase.AwaitingLocation, CamPhase.Broadcasting)
            if (!camGenerationDue(elapsedMs, sampledLocation)) {
                handler.postDelayed(this, camTriggerCheckMs)
                return
            }
            val referenceTimeMs = sampledLocation.time
            val packet = ItsG5FrameBuilder.camFrame(
                identity,
                camStationType,
                CamPosition.fromLocation(sampledLocation),
                referenceTimeMs,
                sequenceCounters,
                camVehicleDimensions,
            )
            if (transmit(packet)) {
                lastCamGeneratedElapsedMs = elapsedMs
                lastCamLocation = sampledLocation
            }
            handler.postDelayed(this, camTriggerCheckMs)
        }
    }

    /**
     * How long the broadcaster sleeps next. A fixed 100 ms look would cap it at 10 CAMs per second
     * whatever the interval asks for, so it follows the interval down into the stress-test range.
     */
    private val camTriggerCheckMs: Long get() = CamInterval.triggerCheckMs(camIntervalMs)

    /**
     * The debug menu is the only thing between an interval and the radio, so taking it away has to
     * reach the bridge itself rather than the page: a recreated activity has not yet heard that a CAM
     * is broadcasting, and would leave a sub-standard one running. The broadcaster reads the interval
     * on every tick, so lowering it here is the whole repair.
     */
    private val camPrefsListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        if (key == PREF_DEBUG_MENU_ENABLED && !prefs.getBoolean(PREF_DEBUG_MENU_ENABLED, false)) handler.post {
            if (closed) return@post
            val standard = CamInterval.clamp(camIntervalMs, stressTestEnabled = false)
            if (standard != camIntervalMs) {
                camIntervalMs = standard
                prefs.edit().putInt(PREF_CAM_INTERVAL_MS, standard).apply()
                if (enabled) publishStatus("CAM interval back to the standard $standard ms")
            }
        }
    }

    /**
     * Applies the CAM privacy mode: while randomization is enabled the station periodically
     * switches to a fresh MAC address, station ID, and randomized transmit sequence counters so
     * receivers cannot correlate successive CAMs into one tracked vehicle trail. The first CAM
     * after enabling already uses a rotated identity so the stored identity is never transmitted.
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
        lastCamLocation = null
        publishStatus("CAM identity randomized to ${formatMac(identity.macAddress)}")
    }

    private fun camGenerationDue(nowElapsedMs: Long, location: Location?): Boolean {
        val elapsed = nowElapsedMs - lastCamGeneratedElapsedMs
        if (lastCamGeneratedElapsedMs == 0L || elapsed >= camIntervalMs) return true
        if (elapsed < CamInterval.motionTriggerFloorMs(camIntervalMs)) return false
        val previous = lastCamLocation ?: return false
        val current = location ?: return false
        if (previous.distanceTo(current) > 4f) return true
        if (previous.hasSpeed() && current.hasSpeed() &&
            kotlin.math.abs(previous.speed - current.speed) > 0.5f
        ) return true
        if (previous.hasBearing() && current.hasBearing()) {
            val raw = kotlin.math.abs(previous.bearing - current.bearing).mod(360f)
            if (minOf(raw, 360f - raw) > 4f) return true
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
        // The debug menu is the only way into the sub-standard range, and it is checked here rather
        // than trusted from the page: a stored or forged intent must not broadcast 1000 CAMs per second.
        camIntervalMs = CamInterval.clamp(requestedIntervalMs, camStressTestEnabled())
        camMacRandomizationEnabled = randomizeIdentity
        camRandomizationIntervalMs = requestedRandomizationIntervalMs
            .coerceIn(MIN_CAM_RANDOMIZATION_INTERVAL_MS, MAX_CAM_RANDOMIZATION_INTERVAL_MS)
        camVehicleDimensions = dimensions
        prefs.edit()
            .putInt(PREF_CAM_VEHICLE_LENGTH_DM, dimensions.lengthDm ?: 0)
            .putInt(PREF_CAM_VEHICLE_WIDTH_DM, dimensions.widthDm ?: 0)
            .putInt(PREF_CAM_TRAILER, dimensions.trailer.code)
            .putInt(PREF_CAM_INTERVAL_MS, camIntervalMs)
            .putBoolean(PREF_CAM_RANDOMIZE_MAC, camMacRandomizationEnabled)
            .putInt(PREF_CAM_RANDOMIZATION_INTERVAL_MS, camRandomizationIntervalMs)
            .apply()
        handler.removeCallbacks(camBroadcaster)
        if (requested) {
            if (!startLocationUpdates()) {
                stop()
                reportError("Location permission is required for CAM broadcast")
                return
            }
            currentPhase.value = CamPhase.AwaitingLocation
            try { updateForeground() } catch (e: Exception) {
                stop()
                reportError("CAM foreground permission unavailable: ${e.message}")
                return
            }
            lastCamGeneratedElapsedMs = 0
            lastCamLocation = null
            // A zero rotation stamp makes the first broadcaster tick start from a fresh identity.
            lastCamIdentityRotationElapsedMs = 0L
            if (!camMacRandomizationEnabled) identity = baseCamIdentity
            prefs.edit().putBoolean(PREF_CAM_ENABLED, true).apply()
            handler.post(camBroadcaster)
        } else {
            stop()
            runCatching { updateForeground() }
        }
        publishStatus(if (enabled) "CAM broadcast enabled" else "CAM broadcast disabled")
    }

    private fun startLocationUpdates(): Boolean {
        if (context.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) return false
        runCatching {
            locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { lastLocation = it }
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, 100L, 0f, locationListener, handler.looper)
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER, 250L, 0f, locationListener, handler.looper)
            }
        }.onFailure {
            reportError("Location unavailable: ${it.message}")
            return false
        }
        return true
    }

    private fun stopLocationUpdates() {
        runCatching { locationManager.removeUpdates(locationListener) }
    }

    private fun loadOrCreateCamIdentity(): CamIdentity {
        val storedId = prefs.getLong(PREF_CAM_STATION_ID, -1L)
        val storedMac = prefs.getString(PREF_CAM_MAC, null)?.let(::parseMac)
        if (storedId in 0..0xffff_ffffL && storedMac != null) {
            return CamIdentity(storedId, storedMac)
        }
        val identity = randomizedCamIdentity()
        prefs.edit()
            .putLong(PREF_CAM_STATION_ID, identity.stationId)
            .putString(PREF_CAM_MAC, formatMac(identity.macAddress))
            .apply()
        return identity
    }

    private fun formatMac(address: ByteArray): String =
        address.joinToString(":") { "%02x".format(it) }

    private fun parseMac(value: String): ByteArray? {
        val parts = value.split(":")
        if (parts.size != 6) return null
        return runCatching { ByteArray(6) { parts[it].toInt(16).toByte() } }.getOrNull()
    }

    /** The debug menu of Settings, which is what allows a CAM interval below the standard's 10 Hz. */
    private fun camStressTestEnabled(): Boolean =
        prefs.getBoolean(PREF_DEBUG_MENU_ENABLED, false)

    private fun loadCamSettings() {
        val vehicleTypeCode = when {
            prefs.contains(PREF_VEHICLE_TYPE) ->
                prefs.getInt(PREF_VEHICLE_TYPE, StationType.PEDESTRIAN.code)
            prefs.contains(PREF_SREM_PROFILE) ->
                prefs.getInt(PREF_SREM_PROFILE, StationType.PEDESTRIAN.code)
            else -> prefs.getInt(PREF_CAM_STATION_TYPE, StationType.PEDESTRIAN.code)
        }
        camStationType = StationType.selectableFromCode(vehicleTypeCode)
        camIntervalMs = CamInterval.clamp(
            prefs.getInt(PREF_CAM_INTERVAL_MS, DEFAULT_CAM_INTERVAL_MS),
            prefs.getBoolean(PREF_DEBUG_MENU_ENABLED, false),
        )
        camMacRandomizationEnabled = prefs.getBoolean(PREF_CAM_RANDOMIZE_MAC, true)
        camRandomizationIntervalMs = prefs
            .getInt(PREF_CAM_RANDOMIZATION_INTERVAL_MS, DEFAULT_CAM_RANDOMIZATION_INTERVAL_MS)
            .coerceIn(MIN_CAM_RANDOMIZATION_INTERVAL_MS, MAX_CAM_RANDOMIZATION_INTERVAL_MS)
        camVehicleDimensions = VehicleDimensions(
            lengthDm = prefs.getInt(PREF_CAM_VEHICLE_LENGTH_DM, 0).takeIf { it > 0 },
            widthDm = prefs.getInt(PREF_CAM_VEHICLE_WIDTH_DM, 0).takeIf { it > 0 },
            trailer = VehicleDimensions.Trailer.fromCode(prefs.getInt(PREF_CAM_TRAILER, 0)),
        )
    }

    private companion object {
        const val MAX_LOCATION_AGE_MS = 5_000L
    }
}
