package org.opentrafficmap.citstogo.ui

import org.opentrafficmap.citstogo.data.PhonePlacement
import org.opentrafficmap.citstogo.ui.home.UsbDeviceOption
import org.opentrafficmap.citstogo.ui.theme.ThemeMode
import org.opentrafficmap.citstogo.ui.home.PacketSource
import org.opentrafficmap.citstogo.cam.VehicleDimensions
import org.opentrafficmap.citstogo.data.SessionRuntime
import org.opentrafficmap.citstogo.data.ReconnectSettings
import org.opentrafficmap.citstogo.data.SettingsEdit
import org.opentrafficmap.citstogo.data.SremState
import org.opentrafficmap.citstogo.intersection.IntersectionSnapshot
import org.opentrafficmap.citstogo.livemap.LiveMapSnapshot
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.station.DiscoveredStation
import org.opentrafficmap.citstogo.station.StationTableState

internal data class AppChromeState(
    val themeMode: ThemeMode,
    val txApproved: Boolean,
    val debugMenuEnabled: Boolean,
    val approvalPrompt: TxApprovalPromptState,
)

internal data class HomeUiState(
    val devices: List<UsbDeviceOption>,
    val selectedDeviceName: String?,
    val source: PacketSource,
    val runtime: SessionRuntime,
    val vehicleProfile: SremProfile?,
    val reportsTrailer: Boolean,
)

internal data class StationsUiState(
    val stations: List<DiscoveredStation>,
    val table: StationTableState,
)

internal data class CamUiState(
    val status: CamScreenStatus,
    val logLine: String,
    val intervalMs: String,
    val debugMenuEnabled: Boolean,
    val randomizationEnabled: Boolean,
    val randomizationIntervalSeconds: String,
    val profile: SremProfile,
    val trailerProfiles: Set<SremProfile>,
)

internal data class CamScreenStatus(
    val enabled: Boolean = false,
    val connected: Boolean = false,
    val lastError: String = "",
)

internal data class IntersectionUiState(
    val snapshots: List<IntersectionSnapshot>,
    val sortMode: IntersectionSortMode,
    val status: IntersectionScreenStatus,
    val position: DevicePosition?,
    val txApproved: Boolean,
    val profile: SremProfile,
)

internal data class IntersectionScreenStatus(
    val active: Boolean,
    val connected: Boolean,
    val srem: SremState,
)

internal data class MapUiState(
    val snapshot: LiveMapSnapshot?,
    val stations: List<DiscoveredStation>,
    val roadSideUnits: List<DiscoveredStation>,
    val staleAfterMs: Long,
    /** Shows every road side unit instead of those heard within [historyDays]. */
    val allRoadSideUnitsShown: Boolean,
    val historyDays: Int,
    val ownVehicleProfile: SremProfile?,
    val ownTrailer: Boolean,
    val position: DevicePosition?,
    val receiving: Boolean,
)

internal data class SettingsUiState(
    val mqttUri: String,
    val mqttEnabled: Boolean,
    val nodeId: String,
    val queueLength: String,
    val queueAgeSeconds: String,
    val mapStationTimeoutSeconds: Int,
    val mapHistoryDays: Int,
    val txApproved: Boolean,
    val vehicleProfile: SremProfile,
    val vehicleDimensions: Map<SremProfile, VehicleDimensions>,
    val debugMenuEnabled: Boolean,
    val themeMode: ThemeMode,
    val displayAlwaysOn: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val notifyStationDiscovery: Boolean,
    val notifyAppUpdate: Boolean,
    val autoConnectOnPlugin: Boolean,
    val autoRecordOnPlugin: Boolean,
    val autoRecordFolderLabel: String,
    val retryIntervalSeconds: Int = ReconnectSettings.DEFAULT_RETRY_INTERVAL_S,
    val giveUpSeconds: Int = ReconnectSettings.DEFAULT_GIVE_UP_S,
    val smoothPosition: Boolean = true,
    val phonePlacement: PhonePlacement = PhonePlacement.Unset,
)

internal sealed interface SettingsAction {
    data class SetSmoothPosition(val enabled: Boolean) : SettingsAction
    data class SetPhonePlacement(val placement: PhonePlacement, val profile: SremProfile) : SettingsAction
    data class SetMqttEnabled(val enabled: Boolean) : SettingsAction
    data class SetDebugMenuEnabled(val enabled: Boolean) : SettingsAction
    data class SetThemeMode(val mode: ThemeMode) : SettingsAction
    data class SetDisplayAlwaysOn(val enabled: Boolean) : SettingsAction
    data class SetStationDiscoveryNotification(val enabled: Boolean) : SettingsAction
    data class SetAppUpdateNotification(val enabled: Boolean) : SettingsAction
    data class SetAutoConnect(val enabled: Boolean) : SettingsAction
    data class SetAutoRecord(val enabled: Boolean) : SettingsAction
    data class Save(val edit: SettingsEdit) : SettingsAction
    data object ChooseAutoRecordFolder : SettingsAction
    data object EnrollBluetooth : SettingsAction
    data object OpenBatterySettings : SettingsAction
    data object RevokeTxApproval : SettingsAction
}
