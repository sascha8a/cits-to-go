package org.opentrafficmap.citstogo.data

import kotlinx.coroutines.flow.MutableStateFlow
import org.opentrafficmap.citstogo.gnss.PotiDebugOptions
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.opentrafficmap.citstogo.cam.VehicleDimensions
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.station.StationTableState
import org.opentrafficmap.citstogo.transport.ConnectionMode
import org.opentrafficmap.citstogo.ui.IntersectionSortMode
import org.opentrafficmap.citstogo.ui.theme.ThemeMode

/** The persisted preferences that screens show, as one immutable value. */
internal data class UiPreferences(
    val connectionMode: ConnectionMode,
    val replaySourceSelected: Boolean,
    val stationTable: StationTableState,
    val mqttUri: String,
    val mqttEnabled: Boolean,
    val nodeId: String,
    val maxQueueLength: String,
    val maxQueueAgeSeconds: String,
    val intersectionSort: IntersectionSortMode,
    val mapStationTimeoutSeconds: Int,
    val mapHistoryDays: Int,
    val vehicleProfile: SremProfile,
    val vehicleDimensions: Map<SremProfile, VehicleDimensions>,
    val txApproved: Boolean,
    val debugMenuEnabled: Boolean,
    val themeMode: ThemeMode,
    val displayAlwaysOn: Boolean,
    val notifyStationDiscovery: Boolean,
    val notifyAppUpdate: Boolean,
    val autoConnectOnPlugin: Boolean,
    val autoRecordOnPlugin: Boolean,
    val autoRecordFolderUri: String?,
    val retryIntervalSeconds: Int,
    val giveUpSeconds: Int,
    val smoothPosition: Boolean = true,
    val potiDebug: PotiDebugOptions = PotiDebugOptions(),
    val phonePlacement: PhonePlacement = PhonePlacement.Unset,
) {
    /** The answer, or what the vehicle profile suggests until there is one. */
    val effectivePlacement: PhonePlacement
        get() = phonePlacement.takeUnless { it == PhonePlacement.Unset } ?: PhonePlacement.defaultFor(vehicleProfile)

    /** The dimensions of the selected vehicle profile. */
    val selectedDimensions: VehicleDimensions get() = VehicleDimensions.of(vehicleProfile, vehicleDimensions)
}

/**
 * Application-wide, observable view of [AppSettings] for the screens. Every change is written to [AppSettings]
 * first and then re-read, so the state always matches what is stored, including its normalisation.
 */
internal class UiPreferencesStore(private val settings: AppSettings) {
    private val mutableState = MutableStateFlow(read())
    val state: StateFlow<UiPreferences> = mutableState.asStateFlow()
    val value: UiPreferences get() = mutableState.value

    fun setConnectionMode(mode: ConnectionMode) = write { connectionMode = mode }
    fun setReplaySourceSelected(selected: Boolean) = write { replaySourceSelected = selected }
    fun setStationTable(table: StationTableState) = write { stationTable = table }
    fun setMqttEnabled(enabled: Boolean) = write { mqttEnabled = enabled }
    fun setIntersectionSort(mode: IntersectionSortMode) = write { intersectionSort = mode }
    fun setVehicleProfile(profile: SremProfile) = write { vehicleProfile = profile }
    fun setTxApproved(approved: Boolean) = write { txApproved = approved }
    fun setDebugMenuEnabled(enabled: Boolean) = write { debugMenuEnabled = enabled }
    fun setThemeMode(mode: ThemeMode) = write { themeMode = mode }
    fun setDisplayAlwaysOn(enabled: Boolean) = write { displayAlwaysOn = enabled }
    fun setNotifyStationDiscovery(enabled: Boolean) = write { notifyStationDiscovery = enabled }
    fun setNotifyAppUpdate(enabled: Boolean) = write { notifyAppUpdate = enabled }
    fun setAutoConnectOnPlugin(enabled: Boolean) = write { autoConnectOnPlugin = enabled }
    fun setAutoRecordOnPlugin(enabled: Boolean) = write { autoRecordOnPlugin = enabled }
    fun setAutoRecordFolder(uri: String) = write { autoRecordFolder = uri }
    fun setSmoothPosition(enabled: Boolean) = write { smoothPosition = enabled }
    fun setPotiDebug(options: PotiDebugOptions) = write { potiDebugOptions = options.encode() }
    fun setPhonePlacement(placement: PhonePlacement, profile: SremProfile) =
        write { phonePlacement = PhonePlacement.encode(placement, profile) }
    fun save(edit: SettingsEdit) = write { save(edit) }

    private fun write(change: AppSettings.() -> Unit) {
        settings.change()
        mutableState.update { read() }
    }

    private fun read(): UiPreferences {
        val mqtt = settings.mqtt()
        val reconnect = settings.reconnect()
        return UiPreferences(
            connectionMode = settings.connectionMode,
            replaySourceSelected = settings.replaySourceSelected,
            stationTable = settings.stationTable,
            mqttUri = mqtt.brokerUri,
            mqttEnabled = mqtt.enabled,
            nodeId = mqtt.nodeId,
            maxQueueLength = mqtt.queueLength.toString(),
            maxQueueAgeSeconds = mqtt.queueAgeSeconds,
            intersectionSort = settings.intersectionSort,
            mapStationTimeoutSeconds = settings.mapStationTimeoutSeconds,
            mapHistoryDays = settings.mapHistoryDays,
            vehicleProfile = settings.vehicleProfile,
            vehicleDimensions = SremProfile.entries.associateWith(settings::vehicleDimensions),
            txApproved = settings.txApproved,
            debugMenuEnabled = settings.debugMenuEnabled,
            themeMode = settings.themeMode,
            displayAlwaysOn = settings.displayAlwaysOn,
            notifyStationDiscovery = settings.notifyStationDiscovery,
            notifyAppUpdate = settings.notifyAppUpdate,
            autoConnectOnPlugin = settings.autoConnectOnPlugin,
            autoRecordOnPlugin = settings.autoRecordOnPlugin,
            autoRecordFolderUri = settings.autoRecordFolder,
            retryIntervalSeconds = reconnect.retryIntervalSeconds,
            giveUpSeconds = reconnect.giveUpSeconds,
            smoothPosition = settings.smoothPosition,
            potiDebug = PotiDebugOptions.decode(settings.potiDebugOptions),
            phonePlacement = PhonePlacement.decode(settings.phonePlacement, settings.vehicleProfile),
        )
    }
}
