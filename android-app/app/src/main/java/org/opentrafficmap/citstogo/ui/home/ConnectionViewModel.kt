package org.opentrafficmap.citstogo.ui.home

import android.hardware.usb.UsbDevice
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import org.opentrafficmap.citstogo.data.SessionCommand
import org.opentrafficmap.citstogo.data.SessionRepository
import org.opentrafficmap.citstogo.data.SessionRuntime
import org.opentrafficmap.citstogo.data.SourceState
import org.opentrafficmap.citstogo.data.UiPreferences
import org.opentrafficmap.citstogo.data.UiPreferencesStore
import org.opentrafficmap.citstogo.pcap.AutoRecording
import org.opentrafficmap.citstogo.transport.ConnectionMode
import org.opentrafficmap.citstogo.ui.HomeUiState
import org.opentrafficmap.citstogo.ui.PermissionContinuations
import org.opentrafficmap.citstogo.ui.StatusMessages
import org.opentrafficmap.citstogo.ui.screenState

/** The packet source: USB devices, the chosen transport, capture, recording and replay. */
internal class ConnectionViewModel(
    private val repository: SessionRepository,
    private val preferences: UiPreferencesStore,
    private val messages: StatusMessages,
) : ViewModel() {
    private data class Devices(val all: List<UsbDevice> = emptyList(), val selectedName: String? = null)

    private val devices = MutableStateFlow(Devices())

    val runtime: StateFlow<SessionRuntime> = repository.state.map { it.runtime }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, repository.state.value.runtime)

    val home: StateFlow<HomeUiState> = combine(preferences.state, devices, runtime, ::homeState)
        .screenState(viewModelScope, homeState(preferences.value, devices.value, runtime.value))

    val connectionMode: StateFlow<ConnectionMode> = preferences.state.map { it.connectionMode }
        .screenState(viewModelScope, preferences.value.connectionMode)

    val receiverBusy: StateFlow<Boolean> = runtime.map { it.receiverBusy }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, runtime.value.receiverBusy)

    /** The user intent behind each pending system prompt, kept across Activity recreation. */
    val permissions = PermissionContinuations(SystemClock.elapsedRealtime())

    val selectedDevice: UsbDevice?
        get() = devices.value.let { state -> state.all.firstOrNull { it.deviceName == state.selectedName } }
    val selectedTransport: ConnectionMode get() = preferences.value.connectionMode
    val isReceiverBusy: Boolean get() = repository.state.value.runtime.receiverBusy

    fun selectDevice(name: String) = devices.update { it.copy(selectedName = name) }

    fun updateDevices(all: List<UsbDevice>) = devices.update { state ->
        val selected = state.selectedName?.takeIf { name -> all.any { it.deviceName == name } }
        Devices(all, selected ?: all.firstOrNull()?.deviceName)
    }

    /** Picks the home page's source; a transport is remembered while PCAP is picked. */
    fun setPacketSource(source: PacketSource) {
        preferences.setReplaySourceSelected(source == PacketSource.PCAP)
        source.connectionMode?.let(preferences::setConnectionMode)
    }

    fun startCapture(mode: ConnectionMode, deviceName: String? = null, automaticRecording: Boolean? = null) {
        repository.dispatch(
            SessionCommand.Start(
                mode, deviceName, automatic = automaticRecording != null,
                autoRecordTree = preferences.value.autoRecordFolderUri.takeIf { automaticRecording == true },
            ),
        )
    }

    fun resumeCapture() {
        if (repository.state.value.runtime.source is SourceState.Live) repository.dispatch(SessionCommand.Reconnect)
    }

    fun stopCapture() = repository.dispatch(SessionCommand.Stop)
    fun record(uri: String) = repository.dispatch(SessionCommand.Record(uri))
    fun stopRecording() = repository.dispatch(SessionCommand.StopRecording)
    fun replay(uri: String) = repository.dispatch(SessionCommand.Replay(uri))
    fun stopReplay() = repository.dispatch(SessionCommand.StopReplay)

    fun planPlugInCapture(vendorId: Int, usbReserved: Boolean): AutoRecording.Plan {
        if (!AutoRecording.isReceiver(vendorId)) return AutoRecording.Plan(false, false)
        val prefs = preferences.value
        val source = repository.state.value.runtime.source
        return AutoRecording.plan(
            autoConnectEnabled = prefs.autoConnectOnPlugin,
            autoRecordEnabled = prefs.autoRecordOnPlugin,
            folderChosen = AutoRecording.isTreeUri(prefs.autoRecordFolderUri),
            connectionActive = source.active,
            replayActive = source.replaying,
            usbTransport = prefs.connectionMode == ConnectionMode.USB,
            flashing = usbReserved,
        ).also { plan -> plan.notice?.let(messages::show) }
    }

    private fun homeState(prefs: UiPreferences, devices: Devices, runtime: SessionRuntime) = HomeUiState(
        devices.all, devices.selectedName,
        PacketSource.selected(runtime.source, prefs.connectionMode, prefs.replaySourceSelected), runtime,
        prefs.vehicleProfile.takeIf { prefs.txApproved }, prefs.selectedDimensions.reportsTrailer,
    )
}
