package org.opentrafficmap.citstogo.ui

import android.hardware.usb.UsbDevice
import android.net.Uri
import org.opentrafficmap.citstogo.flashing.FirmwareRelease
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlin.math.roundToLong
import kotlinx.coroutines.launch
import org.opentrafficmap.citstogo.*
import org.opentrafficmap.citstogo.bridge.CitsBridgeService
import org.opentrafficmap.citstogo.bridge.ConnectionMode
import org.opentrafficmap.citstogo.cam.VehicleDimensions
import org.opentrafficmap.citstogo.data.SessionCommand
import org.opentrafficmap.citstogo.data.SessionRepository
import org.opentrafficmap.citstogo.data.SessionSnapshot
import org.opentrafficmap.citstogo.flashing.FirmwareFlashLogEntry
import org.opentrafficmap.citstogo.livemap.MapHistoryDays
import org.opentrafficmap.citstogo.livemap.MapStationTimeout
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.station.StationTableState

/** Screen settings and ephemeral presentation state, separate from runtime session state. */
data class MainPresentationState(
    val devices: List<UsbDevice> = emptyList(),
    val bluetoothEnrollmentRunning: Boolean = false,
    val bluetoothEnrollmentMessage: String = "",
    val bluetoothEnrollmentError: Boolean = false,
    val selectedDeviceName: String? = null,
    val connectionMode: ConnectionMode = ConnectionMode.USB,
    val stationTableState: StationTableState = StationTableState.DEFAULT,
    val mqttUri: String = "",
    val mqttEnabled: Boolean = true,
    val nodeId: String = "",
    val maxQueueLength: String = "",
    val maxQueueAgeSeconds: String = "",
    val logLine: String = "",
    val intersectionSortMode: IntersectionSortMode = IntersectionSortMode.FirstReceived,
    val mapStationTimeoutSeconds: Int = MapStationTimeout.DEFAULT_SECONDS,
    val mapHistoryShown: Boolean = false,
    val mapHistoryDays: Int = MapHistoryDays.ALL,
    val currentPosition: DevicePosition? = null,
    val sremProfile: SremProfile = SremProfile.PEDESTRIAN,
    val vehicleDimensions: Map<SremProfile, VehicleDimensions> = emptyMap(),
    val camIntervalMs: String = CitsBridgeService.DEFAULT_CAM_INTERVAL_MS.toString(),
    val camRandomizationEnabled: Boolean = true,
    val camRandomizationIntervalSeconds: String = (CitsBridgeService.DEFAULT_CAM_RANDOMIZATION_INTERVAL_MS / 1000).toString(),
    val txApproved: Boolean = false,
    val debugMenuEnabled: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.System,
    val displayAlwaysOnEnabled: Boolean = false,
    val batteryOptimizationIgnored: Boolean = true,
    val stationDiscoveryNotificationEnabled: Boolean = true,
    val appUpdateNotificationEnabled: Boolean = true,
    val autoConnectOnPluginEnabled: Boolean = false,
    val autoRecordOnPluginEnabled: Boolean = false,
    val autoRecordFolderUri: String? = null,
    val txApprovalPromptState: TxApprovalPromptState = TxApprovalPromptState.Hidden,
    val flashingState: FirmwareFlashingState = FirmwareFlashingState.initial(BuildConfig.VERSION_NAME),
    val flashingLog: List<FirmwareFlashLogEntry> = emptyList(),
)

data class MainUiState(val presentation: MainPresentationState, val session: SessionSnapshot)

/** Retained, immutable UI state and typed actions; never owns a connection or Activity. */
class MainViewModel(private val repository: SessionRepository) : ViewModel() {
    private val mutablePresentation = MutableStateFlow(MainPresentationState())
    val presentation = mutablePresentation.asStateFlow()
    val session = repository.state
    val uiState = combine(presentation, session, ::MainUiState)
        .stateIn(viewModelScope, SharingStarted.Eagerly, MainUiState(presentation.value, session.value))
    internal var initialized = false
    // Platform continuations survive configuration changes; no Activity reference is stored here.
    internal var startAfterPermission: UsbDevice? = null
    internal var enrollmentAfterPermission = false
    internal var enrollmentAfterBluetoothPermission = false
    internal var autoStartRecordAfterPermission: Boolean? = null
    internal var enableCamAfterPermission = false
    internal var firmwareRelease: FirmwareRelease? = null
    internal var customFirmwareUri: Uri? = null
    internal var releaseLookupRunning = false
    internal var flashAfterPermission = false
    internal var flashAfterStop = false

    init {
        viewModelScope.launch {
            session.map { it.logLine }.distinctUntilChanged().collect { line ->
                if (line.isNotBlank()) update { it.copy(logLine = line) }
            }
        }
    }
    fun update(transform: (MainPresentationState) -> MainPresentationState) { mutablePresentation.update(transform) }
    fun dispatch(command: SessionCommand) { repository.dispatch(command) }
    fun startCapture(automaticRecording: Boolean?) {
        val state = presentation.value
        dispatch(SessionCommand.Start(state.connectionMode, state.selectedDeviceName, state.mqttUri.trim(),
            state.nodeId.trim(), parseMaxQueueLength(state.maxQueueLength), parseMaxQueueAgeMs(state.maxQueueAgeSeconds),
            state.mqttEnabled, automatic = automaticRecording != null,
            autoRecordTree = state.autoRecordFolderUri.takeIf { automaticRecording == true }))
    }
    fun replay(uri: String) = dispatch(SessionCommand.Replay(uri, presentation.value.nodeId))
    fun setMqttEnabled(enabled: Boolean) {
        update { it.copy(mqttEnabled = enabled) }
        if (session.value.status.running) dispatch(SessionCommand.SetMqttEnabled(enabled))
    }
    fun parseMaxQueueLength(value: String): Int = value.trim().toIntOrNull()?.coerceAtLeast(1)
        ?: CitsBridgeService.DEFAULT_MQTT_MAX_QUEUE_LENGTH
    fun parseMaxQueueAgeMs(value: String): Long = value.trim().toDoubleOrNull()
        ?.takeIf { it.isFinite() }?.let { (it * 1_000.0).roundToLong().coerceAtLeast(0L) }
        ?: CitsBridgeService.DEFAULT_MQTT_MAX_QUEUE_AGE_MS

    companion object {
        fun factory(repository: SessionRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(MainViewModel::class.java))
                return MainViewModel(repository) as T
            }
        }
    }
}
