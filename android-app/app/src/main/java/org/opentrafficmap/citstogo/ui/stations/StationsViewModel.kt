package org.opentrafficmap.citstogo.ui.stations

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import org.opentrafficmap.citstogo.data.SessionCommand
import org.opentrafficmap.citstogo.data.SessionRepository
import org.opentrafficmap.citstogo.data.UiPreferencesStore
import org.opentrafficmap.citstogo.station.StationColumn
import org.opentrafficmap.citstogo.station.StationTableState
import org.opentrafficmap.citstogo.ui.StationsUiState
import org.opentrafficmap.citstogo.ui.screenState

/** The Discovered Stations table: live stations plus the saved table layout. */
internal class StationsViewModel(
    private val repository: SessionRepository,
    private val preferences: UiPreferencesStore,
) : ViewModel() {
    /** A column width being dragged; saved only when the drag ends. */
    private val draggedTable = MutableStateFlow<StationTableState?>(null)
    private val table = combine(preferences.state.map { it.stationTable }.distinctUntilChanged(), draggedTable) { saved, dragged ->
        dragged ?: saved
    }

    val state: StateFlow<StationsUiState> = combine(table, repository.stations) { table, stations ->
        StationsUiState(stations.stations, table)
    }.screenState(viewModelScope, StationsUiState(repository.state.value.stations.stations, preferences.value.stationTable))

    fun setTable(table: StationTableState) {
        preferences.setStationTable(table)
        draggedTable.value = null
    }

    fun previewColumnWidth(column: StationColumn, width: Int) =
        draggedTable.update { (it ?: preferences.value.stationTable).withWidth(column, width) }

    fun saveColumnWidths() {
        draggedTable.value?.let(::setTable)
    }

    fun clearStations(includeRoadSideUnits: Boolean) = repository.dispatch(SessionCommand.ClearStations(includeRoadSideUnits))
}
