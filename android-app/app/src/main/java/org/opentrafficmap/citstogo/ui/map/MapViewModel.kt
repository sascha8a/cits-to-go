package org.opentrafficmap.citstogo.ui.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.opentrafficmap.citstogo.data.SessionRepository
import org.opentrafficmap.citstogo.data.SessionRuntime
import org.opentrafficmap.citstogo.data.StationSnapshot
import org.opentrafficmap.citstogo.data.UiPreferences
import org.opentrafficmap.citstogo.data.UiPreferencesStore
import org.opentrafficmap.citstogo.livemap.LiveMapSnapshot
import org.opentrafficmap.citstogo.ui.DevicePosition
import org.opentrafficmap.citstogo.ui.DevicePositionStore
import org.opentrafficmap.citstogo.ui.MapUiState
import org.opentrafficmap.citstogo.ui.screenState

/** The live map: ITS objects, stations, the phone's position and the own vehicle while CAM is on. */
internal class MapViewModel(
    repository: SessionRepository,
    private val preferences: UiPreferencesStore,
    position: DevicePositionStore,
) : ViewModel() {
    private data class Status(val receiving: Boolean, val camEnabled: Boolean)

    private val status = repository.state.map { status(it.runtime) }.distinctUntilChanged()

    val state: StateFlow<MapUiState> = combine(
        preferences.state, repository.map, repository.stations, status, position.position, ::mapState,
    ).screenState(
        viewModelScope,
        repository.state.value.let { session ->
            mapState(preferences.value, session.map, session.stations, status(session.runtime), position.position.value)
        },
    )

    fun setHistoryShown(shown: Boolean) = preferences.setMapHistoryShown(shown)

    private fun status(runtime: SessionRuntime) = Status(runtime.source.active, runtime.tx.camEnabled)

    private fun mapState(
        prefs: UiPreferences,
        snapshot: LiveMapSnapshot?,
        stations: StationSnapshot,
        status: Status,
        position: DevicePosition?,
    ) = MapUiState(
        snapshot, stations.stations, stations.roadSideUnits, prefs.mapStationTimeoutSeconds * 1_000L,
        prefs.mapHistoryShown, prefs.mapHistoryDays, prefs.vehicleProfile.takeIf { status.camEnabled },
        status.camEnabled && prefs.selectedDimensions.reportsTrailer, position, status.receiving,
    )
}
