package org.opentrafficmap.citstogo.ui.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import org.opentrafficmap.citstogo.data.SessionRepository
import org.opentrafficmap.citstogo.data.SessionRuntime
import org.opentrafficmap.citstogo.data.StationSnapshot
import org.opentrafficmap.citstogo.data.UiPreferences
import org.opentrafficmap.citstogo.data.UiPreferencesStore
import org.opentrafficmap.citstogo.gnss.PotiDebug
import org.opentrafficmap.citstogo.livemap.LiveMapSnapshot
import org.opentrafficmap.citstogo.ui.DevicePosition
import org.opentrafficmap.citstogo.ui.MapUiState
import org.opentrafficmap.citstogo.ui.screenState

/** The live map: ITS objects, stations, the phone's position and the own vehicle while CAM is on. */
internal class MapViewModel(
    repository: SessionRepository,
    private val preferences: UiPreferencesStore,
    position: StateFlow<DevicePosition?>,
    /** The PoTi node's poses, drawn while the debug menu is on. */
    val potiDebug: StateFlow<PotiDebug?>,
) : ViewModel() {
    private data class Status(val receiving: Boolean, val camEnabled: Boolean)

    private val status = repository.state.map { status(it.runtime) }.distinctUntilChanged()

    // Not persisted: each app start shows the road side units of the last days again.
    private val allRoadSideUnitsShown = MutableStateFlow(false)

    val state: StateFlow<MapUiState> = combine(
        combine(preferences.state, allRoadSideUnitsShown, ::Pair),
        repository.map, repository.stations, status, position,
    ) { (prefs, allShown), snapshot, stations, status, position ->
        mapState(prefs, allShown, snapshot, stations, status, position)
    }.screenState(
        viewModelScope,
        repository.state.value.let { session ->
            mapState(
                preferences.value, allRoadSideUnitsShown.value, session.map, session.stations, status(session.runtime),
                position.value,
            )
        },
    )

    fun setAllRoadSideUnitsShown(shown: Boolean) = allRoadSideUnitsShown.update { shown }

    private fun status(runtime: SessionRuntime) = Status(runtime.source.active, runtime.tx.camEnabled)

    private fun mapState(
        prefs: UiPreferences,
        allRoadSideUnitsShown: Boolean,
        snapshot: LiveMapSnapshot?,
        stations: StationSnapshot,
        status: Status,
        position: DevicePosition?,
    ) = MapUiState(
        snapshot, stations.stations, stations.roadSideUnits, prefs.mapStationTimeoutSeconds * 1_000L,
        allRoadSideUnitsShown, prefs.mapHistoryDays, prefs.vehicleProfile.takeIf { status.camEnabled },
        status.camEnabled && prefs.selectedDimensions.reportsTrailer, position, status.receiving,
    )
}
