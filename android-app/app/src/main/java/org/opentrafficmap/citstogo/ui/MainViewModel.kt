package org.opentrafficmap.citstogo.ui

import android.hardware.usb.UsbDevice
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch
import org.opentrafficmap.citstogo.*
import org.opentrafficmap.citstogo.pcap.AutoRecording
import org.opentrafficmap.citstogo.transport.ConnectionMode
import org.opentrafficmap.citstogo.cam.CamInterval
import org.opentrafficmap.citstogo.cam.VehicleDimensions
import org.opentrafficmap.citstogo.data.AppSettings
import org.opentrafficmap.citstogo.data.CamSettings
import org.opentrafficmap.citstogo.data.SessionCommand
import org.opentrafficmap.citstogo.data.SessionRepository
import org.opentrafficmap.citstogo.data.SessionRuntime
import org.opentrafficmap.citstogo.data.SettingsEdit
import org.opentrafficmap.citstogo.data.SourceState
import org.opentrafficmap.citstogo.data.StationSnapshot
import org.opentrafficmap.citstogo.intersection.IntersectionSnapshot
import org.opentrafficmap.citstogo.livemap.LiveMapSnapshot
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.srem.isFreshForSrem
import org.opentrafficmap.citstogo.srem.sremPackageRequestTimeMs
import org.opentrafficmap.citstogo.station.StationColumn
import org.opentrafficmap.citstogo.station.StationTableState
import org.opentrafficmap.citstogo.ui.home.PacketSource
import org.opentrafficmap.citstogo.ui.theme.ThemeMode

/** Screen settings and ephemeral presentation state, separate from runtime session state. */
private data class MainPresentationState(
    val connectionMode: ConnectionMode,
    val replaySourceSelected: Boolean,
    val stationTableState: StationTableState,
    val mqttUri: String,
    val mqttEnabled: Boolean,
    val nodeId: String,
    val maxQueueLength: String,
    val maxQueueAgeSeconds: String,
    val intersectionSortMode: IntersectionSortMode,
    val mapStationTimeoutSeconds: Int,
    val mapHistoryShown: Boolean,
    val mapHistoryDays: Int,
    val sremProfile: SremProfile,
    val vehicleDimensions: Map<SremProfile, VehicleDimensions>,
    val camIntervalMs: String,
    val camRandomizationEnabled: Boolean,
    val camRandomizationIntervalSeconds: String,
    val txApproved: Boolean,
    val debugMenuEnabled: Boolean,
    val themeMode: ThemeMode,
    val displayAlwaysOnEnabled: Boolean,
    val stationDiscoveryNotificationEnabled: Boolean,
    val appUpdateNotificationEnabled: Boolean,
    val autoConnectOnPluginEnabled: Boolean,
    val autoRecordOnPluginEnabled: Boolean,
    val autoRecordFolderUri: String?,
    val devices: List<UsbDevice> = emptyList(),
    val selectedDeviceName: String? = null,
    val logLine: String = "",
    val currentPosition: DevicePosition? = null,
    val batteryOptimizationIgnored: Boolean = true,
    val txApprovalPromptState: TxApprovalPromptState = TxApprovalPromptState.Hidden,
)

/** Retained, immutable UI state and typed actions; never owns a connection or Activity. */
internal class MainViewModel(
    private val repository: SessionRepository,
    private val settings: AppSettings,
) : ViewModel() {
    private val mutablePresentation = MutableStateFlow(initialPresentation())
    // Buffered so a message raised while the Activity is paused (e.g. under a permission dialog) still shows once.
    private val pendingMessages = Channel<String>(capacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** One-shot status messages for the snackbar; collect from a single place. */
    val messages: Flow<String> = pendingMessages.receiveAsFlow()
    private val presentation = mutablePresentation
    private val session = repository.state
    private val initial = presentation.value
    private val initialSession = session.value
    val runtime = session.map { it.runtime }.screenState(initialSession.runtime)

    val chrome = presentation.map { it.chrome() }.screenState(initial.chrome())
    val settingsScreen = presentation.map { it.settingsScreen() }.screenState(initial.settingsScreen())
    val home = combine(presentation, runtime) { state, status -> state.home(status) }
        .screenState(initial.home(initialSession.runtime))
    val stations = combine(presentation.map { it.stationTableState }.distinctUntilChanged(), repository.stations, ::stationsScreen)
        .screenState(stationsScreen(initial.stationTableState, initialSession.stations))
    val cam = combine(presentation, runtime.map(::camStatus).distinctUntilChanged()) { state, status ->
        state.camScreen(status)
    }.screenState(initial.camScreen(camStatus(initialSession.runtime)))
    val intersection = combine(
        presentation, repository.intersections, runtime.map(::intersectionStatus).distinctUntilChanged(),
    ) { state, snapshots, status -> state.intersectionScreen(snapshots, status) }
        .screenState(initial.intersectionScreen(initialSession.intersections, intersectionStatus(initialSession.runtime)))
    private val mapStatus = runtime.map { it.source.active to it.tx.camEnabled }.distinctUntilChanged()
    val mapPage = combine(presentation, repository.map, repository.stations, mapStatus) { state, snapshot, stations, status ->
        state.mapScreen(snapshot, stations, receiving = status.first, camEnabled = status.second)
    }.screenState(
        initial.mapScreen(initialSession.map, initialSession.stations, initialSession.runtime.source.active, initialSession.runtime.tx.camEnabled),
    )
    val connectionMode = presentation.map { it.connectionMode }.screenState(initial.connectionMode)
    val receiverBusy = runtime.map { it.receiverBusy }.screenState(initialSession.runtime.receiverBusy)
    val keepScreenOn = presentation.map { it.displayAlwaysOnEnabled }.screenState(initial.displayAlwaysOnEnabled)

    private fun <T> Flow<T>.screenState(initialValue: T) =
        distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, initialValue)

    private fun MainPresentationState.chrome() =
        AppChromeState(themeMode, txApproved, debugMenuEnabled, txApprovalPromptState)

    private fun MainPresentationState.home(runtime: SessionRuntime) = HomeUiState(
        devices, selectedDeviceName, PacketSource.selected(runtime.source, connectionMode, replaySourceSelected), runtime,
        sremProfile.takeIf { txApproved }, VehicleDimensions.of(sremProfile, vehicleDimensions).reportsTrailer,
    )

    private fun stationsScreen(table: StationTableState, stations: StationSnapshot) =
        StationsUiState(stations.stations, table)

    private fun camStatus(runtime: SessionRuntime) =
        CamScreenStatus(runtime.tx.camEnabled, runtime.source.connected, runtime.lastError)

    private fun MainPresentationState.camScreen(status: CamScreenStatus) = CamUiState(
        status, logLine, camIntervalMs, debugMenuEnabled, camRandomizationEnabled,
        camRandomizationIntervalSeconds, sremProfile,
        SremProfile.entries.filterTo(mutableSetOf()) { VehicleDimensions.of(it, vehicleDimensions).reportsTrailer },
    )

    private fun intersectionStatus(runtime: SessionRuntime) =
        IntersectionScreenStatus(runtime.source.active, runtime.source.connected, runtime.srem)

    private fun MainPresentationState.intersectionScreen(
        snapshots: List<IntersectionSnapshot>,
        status: IntersectionScreenStatus,
    ) = IntersectionUiState(snapshots, intersectionSortMode, status, currentPosition, txApproved, sremProfile)

    private fun MainPresentationState.mapScreen(
        snapshot: LiveMapSnapshot?,
        stations: StationSnapshot,
        receiving: Boolean,
        camEnabled: Boolean,
    ) = MapUiState(
        snapshot, stations.stations, stations.roadSideUnits, mapStationTimeoutSeconds * 1_000L,
        mapHistoryShown, mapHistoryDays, sremProfile.takeIf { camEnabled },
        camEnabled && VehicleDimensions.of(sremProfile, vehicleDimensions).reportsTrailer, currentPosition, receiving,
    )

    private fun MainPresentationState.settingsScreen() = SettingsUiState(
        mqttUri, mqttEnabled, nodeId, maxQueueLength, maxQueueAgeSeconds, mapStationTimeoutSeconds,
        mapHistoryDays, txApproved, sremProfile, vehicleDimensions, debugMenuEnabled, themeMode,
        displayAlwaysOnEnabled, batteryOptimizationIgnored, stationDiscoveryNotificationEnabled,
        appUpdateNotificationEnabled, autoConnectOnPluginEnabled, autoRecordOnPluginEnabled,
        AutoRecording.folderLabel(autoRecordFolderUri),
    )
    val permissions = PermissionContinuations(android.os.SystemClock.elapsedRealtime())
    private var lastShakeElapsedMs: Long? = null

    fun onLocationPermissionResult(granted: Boolean) {
        if (!permissions.finishLocation()) return
        if (granted) configureCam(true) else showMessage("Location permission denied; CAM remains off")
    }

    init {
        viewModelScope.launch {
            session.map { it.logLine }.distinctUntilChanged().collect { line ->
                if (line.isNotBlank()) showMessage(line)
            }
        }
    }
    private fun update(transform: (MainPresentationState) -> MainPresentationState) { mutablePresentation.update(transform) }
    private fun dispatch(command: SessionCommand) { repository.dispatch(command) }
    fun startCapture(mode: ConnectionMode, deviceName: String? = null, automaticRecording: Boolean? = null) {
        val state = presentation.value
        dispatch(SessionCommand.Start(mode, deviceName, automatic = automaticRecording != null,
            autoRecordTree = state.autoRecordFolderUri.takeIf { automaticRecording == true }))
    }
    fun resumeCapture() {
        if (session.value.runtime.source is SourceState.Live) dispatch(SessionCommand.Reconnect)
    }

    fun stopCapture() = dispatch(SessionCommand.Stop)
    fun record(uri: String) = dispatch(SessionCommand.Record(uri))
    fun stopRecording() = dispatch(SessionCommand.StopRecording)
    fun replay(uri: String) = dispatch(SessionCommand.Replay(uri))
    fun stopReplay() = dispatch(SessionCommand.StopReplay)
    fun clearStations(includeRoadSideUnits: Boolean) = dispatch(SessionCommand.ClearStations(includeRoadSideUnits))

    fun previewStationColumnWidth(column: StationColumn, width: Int) =
        update { it.copy(stationTableState = it.stationTableState.withWidth(column, width)) }

    fun saveStationColumnWidths() = setStationTable(presentation.value.stationTableState)

    fun setCamInterval(interval: String) = update { it.copy(camIntervalMs = interval) }
    fun setCamRandomization(enabled: Boolean) = update { it.copy(camRandomizationEnabled = enabled) }
    fun setCamRandomizationInterval(interval: String) = update { it.copy(camRandomizationIntervalSeconds = interval) }

    /** Keeps [message] as the CAM page's last event and queues it once for the app-wide snackbar. */
    fun showMessage(message: String) {
        update { it.copy(logLine = message) }
        pendingMessages.trySend(message)
    }

    val selectedDevice: UsbDevice?
        get() = presentation.value.let { state -> state.devices.firstOrNull { it.deviceName == state.selectedDeviceName } }
    val selectedTransport get() = presentation.value.connectionMode
    val isReceiverBusy get() = session.value.runtime.receiverBusy
    val isTxApproved get() = presentation.value.txApproved

    fun selectDevice(name: String) = update { it.copy(selectedDeviceName = name) }

    fun updateDevices(devices: List<UsbDevice>) = update { state ->
        val selected = state.selectedDeviceName?.takeIf { name -> devices.any { it.deviceName == name } }
        state.copy(devices = devices, selectedDeviceName = selected ?: devices.firstOrNull()?.deviceName)
    }

    fun updatePosition(position: DevicePosition) = update { state ->
        val previous = state.currentPosition
        val accuracy = position.accuracyM
        if (previous == null || position.timeMs >= previous.timeMs ||
            (accuracy != null && (previous.accuracyM == null || accuracy < previous.accuracyM))
        ) state.copy(currentPosition = position) else state
    }

    fun setBatteryOptimizationIgnored(ignored: Boolean) = update { it.copy(batteryOptimizationIgnored = ignored) }

    fun planPlugInCapture(vendorId: Int, usbReserved: Boolean): AutoRecording.Plan {
        if (!AutoRecording.isReceiver(vendorId)) return AutoRecording.Plan(false, false)
        val state = presentation.value
        val source = session.value.runtime.source
        return AutoRecording.plan(
            autoConnectEnabled = state.autoConnectOnPluginEnabled,
            autoRecordEnabled = state.autoRecordOnPluginEnabled,
            folderChosen = AutoRecording.isTreeUri(state.autoRecordFolderUri),
            connectionActive = source.active,
            replayActive = source.replaying,
            usbTransport = state.connectionMode == ConnectionMode.USB,
            flashing = usbReserved,
        ).also { it.notice?.let(::showMessage) }
    }

    /** Returns true if the platform needs to launch a location permission request. */
    fun requestCam(enabled: Boolean, hasLocationPermission: Boolean): Boolean {
        if (!enabled) permissions.cancelPendingCam()
        if (enabled && !isTxApproved) {
            showMessage("TX approval is required before CAM broadcast")
            return false
        }
        if (enabled && !hasLocationPermission) return permissions.awaitLocation(forCam = true)
        configureCam(enabled)
        return false
    }

    private fun configureCam(enabled: Boolean) {
        if (enabled && !isTxApproved) {
            showMessage("TX approval is required before CAM broadcast")
            return
        }
        val state = presentation.value
        val interval = CamInterval.parse(state.camIntervalMs, stressTestEnabled = state.debugMenuEnabled)
        val randomizationMs = CamSettings.parseRandomizationSeconds(state.camRandomizationIntervalSeconds)
        update {
            it.copy(
                camIntervalMs = interval.toString(),
                camRandomizationIntervalSeconds = (randomizationMs / 1_000).toString(),
            )
        }
        dispatch(
            SessionCommand.ConfigureCam(
                enabled, state.sremProfile.stationType, interval, state.camRandomizationEnabled,
                randomizationMs, VehicleDimensions.of(state.sremProfile, state.vehicleDimensions),
            ),
        )
    }

    fun setMqttEnabled(enabled: Boolean) {
        settings.mqttEnabled = enabled
        update { it.copy(mqttEnabled = enabled) }
    }

    fun setConnectionMode(mode: ConnectionMode) {
        settings.connectionMode = mode
        update { it.copy(connectionMode = mode) }
    }

    /** Picks the home page's source; a transport is remembered while PCAP is picked. */
    fun setPacketSource(source: PacketSource) {
        val replay = source == PacketSource.PCAP
        settings.replaySourceSelected = replay
        update { it.copy(replaySourceSelected = replay) }
        source.connectionMode?.let(::setConnectionMode)
    }

    fun setDebugMenuEnabled(enabled: Boolean) {
        settings.debugMenuEnabled = enabled
        update {
            val interval = if (!enabled && CamInterval.outsideStandard(it.camIntervalMs)) {
                CamInterval.STANDARD_MIN_MS.toString()
            } else it.camIntervalMs
            it.copy(debugMenuEnabled = enabled, camIntervalMs = interval)
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        settings.themeMode = mode
        update { it.copy(themeMode = mode) }
    }

    fun setDisplayAlwaysOn(enabled: Boolean) {
        settings.displayAlwaysOn = enabled
        update { it.copy(displayAlwaysOnEnabled = enabled) }
    }

    fun setStationDiscoveryNotification(enabled: Boolean) {
        settings.notifyStationDiscovery = enabled
        update { it.copy(stationDiscoveryNotificationEnabled = enabled) }
    }

    fun setAppUpdateNotification(enabled: Boolean) {
        settings.notifyAppUpdate = enabled
        update { it.copy(appUpdateNotificationEnabled = enabled) }
    }

    fun setAutoConnectOnPlugin(enabled: Boolean) {
        settings.autoConnectOnPlugin = enabled
        update { it.copy(autoConnectOnPluginEnabled = enabled) }
    }

    fun setAutoRecordOnPlugin(enabled: Boolean) {
        settings.autoRecordOnPlugin = enabled
        update { it.copy(autoRecordOnPluginEnabled = enabled) }
    }

    fun setAutoRecordFolder(uri: String) {
        settings.autoRecordFolder = uri
        update { it.copy(autoRecordFolderUri = uri) }
        showMessage("Auto PCAP folder set to ${AutoRecording.folderLabel(uri)}")
    }

    fun setIntersectionSort(mode: IntersectionSortMode) {
        settings.intersectionSort = mode
        update { it.copy(intersectionSortMode = mode) }
    }

    fun setMapHistoryShown(shown: Boolean) {
        settings.mapHistoryShown = shown
        update { it.copy(mapHistoryShown = shown) }
    }

    fun setStationTable(state: StationTableState) {
        settings.stationTable = state
        update { it.copy(stationTableState = state) }
    }

    fun setVehicleProfile(profile: SremProfile) {
        settings.vehicleProfile = profile
        update { it.copy(sremProfile = profile) }
        refreshActiveCam()
    }

    fun onShake(gForce: Float, elapsedMs: Long) {
        val previous = lastShakeElapsedMs
        if (isTxApproved || presentation.value.txApprovalPromptState != TxApprovalPromptState.Hidden ||
            !gForce.isFinite() || gForce < 2.7f || (previous != null && elapsedMs - previous < 1_200L)
        ) return
        lastShakeElapsedMs = elapsedMs
        update { it.copy(txApprovalPromptState = TxApprovalPromptState.Ready) }
        showMessage("Shake detected; TX approval slider unlocked")
    }

    fun grantTxApproval() {
        if (presentation.value.txApprovalPromptState != TxApprovalPromptState.Ready) return
        settings.txApproved = true
        update { it.copy(txApproved = true, txApprovalPromptState = TxApprovalPromptState.Granting) }
        showMessage("TX approval granted")
    }

    fun dismissTxApproval() = update { it.copy(txApprovalPromptState = TxApprovalPromptState.Hidden) }

    fun revokeTxApproval() {
        settings.txApproved = false
        permissions.cancelPendingCam()
        update { it.copy(txApproved = false, txApprovalPromptState = TxApprovalPromptState.Hidden) }
        showMessage("TX approval revoked")
        val runtime = session.value.runtime
        if (runtime.source.active || runtime.tx.camEnabled) dispatch(SessionCommand.RevokeTxApproval)
    }

    fun sendSrem(snapshot: IntersectionSnapshot, inboundLaneId: Int, outboundLaneId: Int) {
        if (!isTxApproved) {
            showMessage("TX approval is required before SREM")
            return
        }
        val map = snapshot.map ?: run {
            showMessage("SREM requires MAPEM geometry")
            return
        }
        val state = presentation.value
        val nowMs = System.currentTimeMillis()
        val position = state.currentPosition?.takeIf { it.isFreshForSrem(nowMs) } ?: run {
            showMessage("SREM requires a fresh location")
            return
        }
        dispatch(
            SessionCommand.SendSrem(
                map.key.region, map.key.id, inboundLaneId, outboundLaneId,
                position.latitudeE7, position.longitudeE7, position.timeMs,
                sremPackageRequestTimeMs(map, inboundLaneId, position, state.sremProfile, nowMs),
                position.heading, position.accuracyM != null, state.sremProfile.preferenceCode,
            ),
        )
        showMessage("SREM request submitted")
    }

    private fun refreshActiveCam() {
        if (session.value.runtime.tx.camEnabled) configureCam(true)
    }

    fun saveSettings(edit: SettingsEdit) {
        val previous = presentation.value
        settings.save(edit)
        val mqtt = settings.mqtt()
        val dimensions = SremProfile.entries.associateWith(settings::vehicleDimensions)
        val mapStationTimeoutSeconds = settings.mapStationTimeoutSeconds
        val mapHistoryDays = settings.mapHistoryDays
        update {
            it.copy(
                mqttUri = mqtt.brokerUri,
                nodeId = mqtt.nodeId,
                maxQueueLength = mqtt.queueLength.toString(),
                maxQueueAgeSeconds = mqtt.queueAgeSeconds,
                sremProfile = edit.vehicleProfile,
                vehicleDimensions = dimensions,
                mapStationTimeoutSeconds = mapStationTimeoutSeconds,
                mapHistoryDays = mapHistoryDays,
            )
        }
        val profile = edit.vehicleProfile
        if (previous.sremProfile != profile ||
            VehicleDimensions.of(profile, previous.vehicleDimensions) != VehicleDimensions.of(profile, dimensions)
        ) refreshActiveCam()
    }

    private fun initialPresentation(): MainPresentationState {
        val mqtt = settings.mqtt()
        val cam = settings.cam()
        return MainPresentationState(
            connectionMode = settings.connectionMode,
            replaySourceSelected = settings.replaySourceSelected,
            stationTableState = settings.stationTable,
            mqttUri = mqtt.brokerUri,
            mqttEnabled = mqtt.enabled,
            nodeId = mqtt.nodeId,
            maxQueueLength = mqtt.queueLength.toString(),
            maxQueueAgeSeconds = mqtt.queueAgeSeconds,
            intersectionSortMode = settings.intersectionSort,
            mapStationTimeoutSeconds = settings.mapStationTimeoutSeconds,
            mapHistoryShown = settings.mapHistoryShown,
            mapHistoryDays = settings.mapHistoryDays,
            sremProfile = settings.vehicleProfile,
            vehicleDimensions = SremProfile.entries.associateWith(settings::vehicleDimensions),
            camIntervalMs = cam.intervalMs.toString(),
            camRandomizationEnabled = cam.randomize,
            camRandomizationIntervalSeconds = (cam.randomizationIntervalMs / 1_000).toString(),
            txApproved = settings.txApproved,
            debugMenuEnabled = settings.debugMenuEnabled,
            themeMode = settings.themeMode,
            displayAlwaysOnEnabled = settings.displayAlwaysOn,
            stationDiscoveryNotificationEnabled = settings.notifyStationDiscovery,
            appUpdateNotificationEnabled = settings.notifyAppUpdate,
            autoConnectOnPluginEnabled = settings.autoConnectOnPlugin,
            autoRecordOnPluginEnabled = settings.autoRecordOnPlugin,
            autoRecordFolderUri = settings.autoRecordFolder,
        )
    }

    companion object {
        internal fun factory(repository: SessionRepository, settings: AppSettings): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(MainViewModel::class.java))
                return MainViewModel(repository, settings) as T
            }
        }
    }
}
