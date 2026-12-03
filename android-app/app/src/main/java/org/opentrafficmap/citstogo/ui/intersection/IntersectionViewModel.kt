package org.opentrafficmap.citstogo.ui.intersection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.opentrafficmap.citstogo.data.SessionRepository
import org.opentrafficmap.citstogo.data.SessionRuntime
import org.opentrafficmap.citstogo.data.UiPreferences
import org.opentrafficmap.citstogo.data.UiPreferencesStore
import org.opentrafficmap.citstogo.intersection.IntersectionSnapshot
import org.opentrafficmap.citstogo.ui.DevicePosition
import org.opentrafficmap.citstogo.ui.DevicePositionStore
import org.opentrafficmap.citstogo.ui.IntersectionScreenStatus
import org.opentrafficmap.citstogo.ui.IntersectionSortMode
import org.opentrafficmap.citstogo.ui.IntersectionUiState
import org.opentrafficmap.citstogo.ui.StatusMessages
import org.opentrafficmap.citstogo.ui.approval.SremRequest
import org.opentrafficmap.citstogo.ui.screenState

/** Received intersections, their signal phases, and SREM requests for a selected movement. */
internal class IntersectionViewModel(
    private val repository: SessionRepository,
    private val preferences: UiPreferencesStore,
    private val position: DevicePositionStore,
    private val messages: StatusMessages,
) : ViewModel() {
    private val status = repository.state.map { status(it.runtime) }.distinctUntilChanged()

    val state: StateFlow<IntersectionUiState> = combine(
        preferences.state, repository.intersections, status, position.position, ::intersectionState,
    ).screenState(
        viewModelScope,
        repository.state.value.let { session ->
            intersectionState(preferences.value, session.intersections, status(session.runtime), position.position.value)
        },
    )

    fun setSortMode(mode: IntersectionSortMode) = preferences.setIntersectionSort(mode)

    fun sendSrem(snapshot: IntersectionSnapshot, inboundLaneId: Int, outboundLaneId: Int) {
        val prefs = preferences.value
        val request = SremRequest.build(
            prefs.txApproved, snapshot, inboundLaneId, outboundLaneId, position.position.value, prefs.vehicleProfile,
            System.currentTimeMillis(),
        )
        when (request) {
            is SremRequest.Ready -> {
                repository.dispatch(request.command)
                messages.show("SREM request submitted")
            }
            SremRequest.NotApproved -> messages.show("TX approval is required before SREM")
            SremRequest.NoMapGeometry -> messages.show("SREM requires MAPEM geometry")
            SremRequest.StalePosition -> messages.show("SREM requires a fresh location")
        }
    }

    private fun status(runtime: SessionRuntime) =
        IntersectionScreenStatus(runtime.source.active, runtime.source.connected, runtime.srem)

    private fun intersectionState(
        prefs: UiPreferences,
        snapshots: List<IntersectionSnapshot>,
        status: IntersectionScreenStatus,
        position: DevicePosition?,
    ) = IntersectionUiState(snapshots, prefs.intersectionSort, status, position, prefs.txApproved, prefs.vehicleProfile)
}
