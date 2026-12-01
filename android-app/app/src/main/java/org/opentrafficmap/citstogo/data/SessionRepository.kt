package org.opentrafficmap.citstogo.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.opentrafficmap.citstogo.bridge.BridgeStatus
import org.opentrafficmap.citstogo.bridge.CitsBridgeService
import org.opentrafficmap.citstogo.bridge.ConnectionMode
import org.opentrafficmap.citstogo.cam.StationType
import org.opentrafficmap.citstogo.cam.VehicleDimensions
import org.opentrafficmap.citstogo.intersection.IntersectionSnapshot
import org.opentrafficmap.citstogo.livemap.LiveMapSnapshot
import org.opentrafficmap.citstogo.station.DiscoveredStation
import org.opentrafficmap.citstogo.station.StationDiscoveryStore

/** All user intent crosses this API; no Activity or Service reference is retained by a ViewModel. */
sealed interface SessionCommand {
    data class Start(
        val mode: ConnectionMode, val deviceName: String?, val mqttUri: String,
        val nodeId: String, val maxQueueLength: Int, val maxQueueAgeMs: Long,
        val mqttEnabled: Boolean, val automatic: Boolean = false, val autoRecordTree: String? = null,
    ) : SessionCommand
    data object Stop : SessionCommand
    data object Reconnect : SessionCommand
    data object Refresh : SessionCommand
    data class SetMqttEnabled(val enabled: Boolean) : SessionCommand
    data class Record(val uri: String) : SessionCommand
    data object StopRecording : SessionCommand
    data class Replay(val uri: String, val nodeId: String, val record: Boolean = false, val publish: Boolean = false) : SessionCommand
    data object StopReplay : SessionCommand
    data class ClearStations(val includeRoadSideUnits: Boolean) : SessionCommand
    data class ConfigureCam(val enabled: Boolean, val stationType: StationType, val intervalMs: Int,
        val randomize: Boolean, val randomizationIntervalMs: Int, val dimensions: VehicleDimensions) : SessionCommand
    data class SendSrem(val region: Int?, val intersectionId: Int, val inboundLaneId: Int, val outboundLaneId: Int,
        val latitudeE7: Int, val longitudeE7: Int, val positionTimeMs: Long, val packageRequestTimeMs: Long,
        val heading: Int, val positionAccurate: Boolean, val profileCode: Int) : SessionCommand
    data object RevokeTxApproval : SessionCommand
}

data class StationSnapshot(val stations: List<DiscoveredStation> = emptyList(), val roadSideUnits: List<DiscoveredStation> = emptyList())

data class SessionSnapshot(
    val status: BridgeStatus = BridgeStatus(),
    val stations: StationSnapshot = StationSnapshot(),
    val intersections: List<IntersectionSnapshot> = emptyList(),
    val map: LiveMapSnapshot? = null,
    val logLine: String = "",
)

interface FeatureRepository {
    val stations: Flow<StationSnapshot>
    val intersections: Flow<List<IntersectionSnapshot>>
    val map: Flow<LiveMapSnapshot?>
}

interface SessionRepository : FeatureRepository {
    val state: StateFlow<SessionSnapshot>
    override val stations get() = state.map { it.stations }.distinctUntilChanged()
    override val intersections get() = state.map { it.intersections }.distinctUntilChanged()
    override val map get() = state.map { it.map }.distinctUntilChanged()
    fun dispatch(command: SessionCommand)
}

/** In-process repository. State survives Activity recreation, never implies a live connection after process death. */
internal class AndroidSessionRepository(context: Context) : SessionRepository {
    private val app = context.applicationContext
    private val mutableState = MutableStateFlow(SessionSnapshot())
    override val state = mutableState.asStateFlow()
    private var owner: Any? = null
    private var hasAttached = false
    init {
        // Loading potentially large station history must not block Activity creation.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val restored = runCatching { initialSnapshot() }.getOrNull() ?: return@launch
            synchronized(this@AndroidSessionRepository) {
                if (!hasAttached) {
                    val previous = mutableState.value
                    mutableState.value = previous.copy(stations = restored.stations,
                        status = previous.status.copy(discoveredDevices = restored.status.discoveredDevices))
                }
            }
        }
    }
    @Volatile var armedRecordingUri: String? = null
        private set
    fun armRecording(uri: String?) { armedRecordingUri = uri }
    @Synchronized fun takeArmedRecording(): String? = armedRecordingUri.also { armedRecordingUri = null }

    @Synchronized fun attach(engine: Any) { owner = engine; hasAttached = true }
    @Synchronized fun publish(engine: Any, snapshot: SessionSnapshot) {
        if (owner === engine) mutableState.value = snapshot
    }
    @Synchronized fun detach(engine: Any) {
        if (owner !== engine) return
        owner = null
        val old = mutableState.value
        mutableState.value = old.copy(status = old.status.copy(
            running = false, replaying = false, pcapRecording = armedRecordingUri != null, camEnabled = false,
            pcapPhase = if (armedRecordingUri != null) "Armed" else old.status.pcapPhase.takeIf { it == "Failed" } ?: "Stopped",
            usbState = if (old.status.running) "Stopped" else old.status.usbState, mqttState = "Disabled", firmwareStatistics = null, bleDebugParameters = null,
        ))
    }

    override fun dispatch(command: SessionCommand) {
        val intent = SessionIntentCodec.encode(app, command)
        // Commands originate from the visible Activity. The engine promotes the host only
        // when actual work has valid foreground prerequisites; idle commands do not start a FGS.
        try {
            app.startService(intent)
        } catch (e: Exception) {
            synchronized(this) {
                val old = mutableState.value
                val error = "Could not start session command: ${e.message}"
                mutableState.value = old.copy(status = old.status.copy(lastError = error), logLine = error)
            }
        }
    }

    private fun initialSnapshot(): SessionSnapshot {
        val prefs = app.getSharedPreferences(CitsBridgeService.PREFS, Context.MODE_PRIVATE)
        val store = StationDiscoveryStore().apply { restore(prefs.getString(CitsBridgeService.PREF_DISCOVERED_STATIONS, null)) }
        val count = prefs.getStringSet(CitsBridgeService.PREF_DISCOVERED_MAC_ADDRESSES, emptySet())?.size?.toLong() ?: 0L
        return SessionSnapshot(status = BridgeStatus(discoveredDevices = count), stations = StationSnapshot(store.snapshot(), store.roadSideUnits()))
    }
}
