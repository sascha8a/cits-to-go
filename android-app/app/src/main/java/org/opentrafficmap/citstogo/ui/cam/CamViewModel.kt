package org.opentrafficmap.citstogo.ui.cam

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.opentrafficmap.citstogo.cam.CamInterval
import org.opentrafficmap.citstogo.cam.VehicleDimensions
import org.opentrafficmap.citstogo.data.CamSettings
import org.opentrafficmap.citstogo.data.SessionCommand
import org.opentrafficmap.citstogo.data.SessionRepository
import org.opentrafficmap.citstogo.data.SessionRuntime
import org.opentrafficmap.citstogo.data.UiPreferences
import org.opentrafficmap.citstogo.data.UiPreferencesStore
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.ui.CamScreenStatus
import org.opentrafficmap.citstogo.ui.CamUiState
import org.opentrafficmap.citstogo.ui.StatusMessages
import org.opentrafficmap.citstogo.ui.screenState

/** The CAM values as typed on the page; parsed and clamped only when CAM is configured. */
internal data class CamDraft(
    val intervalMs: String,
    val randomizationEnabled: Boolean,
    val randomizationIntervalSeconds: String,
) {
    companion object {
        fun from(settings: CamSettings) = CamDraft(
            settings.intervalMs.toString(), settings.randomize, (settings.randomizationIntervalMs / 1_000).toString(),
        )
    }
}

/** The CAM Broadcast page and the CAM configuration sent to the session. */
internal class CamViewModel(
    private val repository: SessionRepository,
    private val preferences: UiPreferencesStore,
    private val messages: StatusMessages,
    initialDraft: CamDraft,
) : ViewModel() {
    private val draft = MutableStateFlow(initialDraft)
    private val status = repository.state.map { status(it.runtime) }.distinctUntilChanged()

    val state: StateFlow<CamUiState> = combine(preferences.state, draft, status, messages.last, ::camState)
        .screenState(
            viewModelScope,
            camState(preferences.value, draft.value, status(repository.state.value.runtime), messages.last.value),
        )

    init {
        // A changed vehicle, from this page or from Settings, is sent to a running CAM straight away.
        viewModelScope.launch {
            preferences.state.map { it.vehicleProfile to it.selectedDimensions }.distinctUntilChanged().drop(1).collect {
                if (repository.state.value.runtime.tx.camEnabled) configureCam(true)
            }
        }
        // Intervals below the standard minimum are a debug-menu stress test.
        viewModelScope.launch {
            preferences.state.map { it.debugMenuEnabled }.distinctUntilChanged().filter { !it }.collect {
                draft.update {
                    if (CamInterval.outsideStandard(it.intervalMs)) it.copy(intervalMs = CamInterval.STANDARD_MIN_MS.toString()) else it
                }
            }
        }
    }

    fun setInterval(interval: String) = draft.update { it.copy(intervalMs = interval) }
    fun setRandomization(enabled: Boolean) = draft.update { it.copy(randomizationEnabled = enabled) }
    fun setRandomizationInterval(interval: String) = draft.update { it.copy(randomizationIntervalSeconds = interval) }
    fun setVehicleProfile(profile: SremProfile) = preferences.setVehicleProfile(profile)

    /** Turns CAM on or off. Returns true if location permission must be granted first. */
    fun requestCam(enabled: Boolean, hasLocationPermission: Boolean): Boolean {
        if (enabled && !preferences.value.txApproved) {
            messages.show("TX approval is required before CAM broadcast")
            return false
        }
        if (enabled && !hasLocationPermission) return true
        configureCam(enabled)
        return false
    }

    /** Continues a [requestCam] that waited for location permission. */
    fun onLocationPermissionResult(granted: Boolean) {
        if (granted) configureCam(true) else messages.show("Location permission denied; CAM remains off")
    }

    private fun configureCam(enabled: Boolean) {
        val prefs = preferences.value
        if (enabled && !prefs.txApproved) {
            messages.show("TX approval is required before CAM broadcast")
            return
        }
        val typed = draft.value
        val interval = CamInterval.parse(typed.intervalMs, stressTestEnabled = prefs.debugMenuEnabled)
        val randomizationMs = CamSettings.parseRandomizationSeconds(typed.randomizationIntervalSeconds)
        draft.update {
            it.copy(intervalMs = interval.toString(), randomizationIntervalSeconds = (randomizationMs / 1_000).toString())
        }
        repository.dispatch(
            SessionCommand.ConfigureCam(
                enabled, prefs.vehicleProfile.stationType, interval, typed.randomizationEnabled,
                randomizationMs, prefs.selectedDimensions,
            ),
        )
    }

    private fun status(runtime: SessionRuntime) =
        CamScreenStatus(runtime.tx.camEnabled, runtime.source.connected, runtime.lastError)

    private fun camState(prefs: UiPreferences, draft: CamDraft, status: CamScreenStatus, lastMessage: String) = CamUiState(
        status, lastMessage, draft.intervalMs, prefs.debugMenuEnabled, draft.randomizationEnabled,
        draft.randomizationIntervalSeconds, prefs.vehicleProfile,
        SremProfile.entries.filterTo(mutableSetOf()) { VehicleDimensions.of(it, prefs.vehicleDimensions).reportsTrailer },
    )
}
