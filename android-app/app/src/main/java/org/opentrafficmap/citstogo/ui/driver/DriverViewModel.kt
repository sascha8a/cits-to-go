package org.opentrafficmap.citstogo.ui.driver

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import org.opentrafficmap.citstogo.data.PhonePlacement
import org.opentrafficmap.citstogo.data.SessionRepository
import org.opentrafficmap.citstogo.data.UiPreferencesStore
import org.opentrafficmap.citstogo.intersection.ApproachTracker
import org.opentrafficmap.citstogo.intersection.DriverSignal
import org.opentrafficmap.citstogo.intersection.IntersectionSnapshot
import org.opentrafficmap.citstogo.intersection.driverSignals
import org.opentrafficmap.citstogo.intersection.isStale
import org.opentrafficmap.citstogo.intersection.visibleLaneIds
import org.opentrafficmap.citstogo.livemap.DriverIntersection
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.ui.DevicePosition
import org.opentrafficmap.citstogo.ui.screenState
import kotlin.math.roundToInt

internal enum class DriverStatus {
    /** No location fix yet. */
    WaitingForPosition,

    /** A fix, but no received MAPEM matches the road the device is on. */
    NoApproach,

    /** An approach was found; its MAPEM is known but no SPATEM arrived (or it is too old to use). */
    NoSignalData,

    Active,
}

internal data class DriverUiState(
    val profile: SremProfile,
    val position: DevicePosition?,
    val status: DriverStatus,
    val intersectionName: String?,
    val distanceToStopLineM: Int?,
    /** Every signal of the approach, left to right. */
    val signals: List<DriverSignal>,
    /** All intersections with a MAPEM, whether matched or not. */
    val intersections: List<DriverIntersection>,
    /** The user has not said yet how the phone travels with this kind of profile. */
    val askPlacement: Boolean = false,
)

/** The signals ahead for the CAM vehicle profile: which lane the device is on, and when its signal changes. */
internal class DriverViewModel(
    repository: SessionRepository,
    private val preferences: UiPreferencesStore,
    position: StateFlow<DevicePosition?>,
    private val viewing: () -> AutoCloseable = { AutoCloseable {} },
) : ViewModel() {
    // Only touched by the single collector of [state], on Dispatchers.Default.
    private val tracker = ApproachTracker()
    private var trackedProfile: SremProfile? = null

    val state: StateFlow<DriverUiState> = combine(
        repository.intersections,
        position,
        preferences.state.map { it.vehicleProfile to (it.phonePlacement == PhonePlacement.Unset) },
        ticker(),
    ) { snapshots, fix, (profile, ask), nowMs -> compute(snapshots, fix, profile, nowMs).copy(askPlacement = ask) }
        .flowOn(Dispatchers.Default)
        .screenState(viewModelScope, waiting(preferences.value.vehicleProfile, emptyList()))

    /** The screen is in front of the user until the returned handle is closed. */
    fun startViewing(): AutoCloseable = viewing()

    fun choosePlacement(placement: PhonePlacement) = preferences.setPhonePlacement(placement, preferences.value.vehicleProfile)

    private fun waiting(profile: SremProfile, intersections: List<DriverIntersection>) =
        DriverUiState(profile, null, DriverStatus.WaitingForPosition, null, null, emptyList(), intersections)

    private fun compute(
        snapshots: List<IntersectionSnapshot>,
        fix: DevicePosition?,
        profile: SremProfile,
        nowMs: Long,
    ): DriverUiState {
        if (trackedProfile != profile) {
            // A different lane type may apply to the same spot.
            trackedProfile = profile
            tracker.clear()
        }
        val intersections = snapshots.mapNotNull { snapshot ->
            val map = snapshot.map ?: return@mapNotNull null
            DriverIntersection(map, snapshot.spat?.takeUnless { it.isStale(nowMs) }, visibleLaneIds(map, profile))
        }
        if (fix == null) return waiting(profile, intersections)

        val tracked = tracker.update(fix, intersections.map { it.map }, profile)
        val approach = tracked.approach
        val matched = intersections.firstOrNull { it.map.key == approach?.key }
        if (approach == null || matched == null) {
            return waiting(profile, intersections).copy(position = tracked.position, status = DriverStatus.NoApproach)
        }
        val signals = driverSignals(matched.map, matched.spat, approach.laneIds, nowMs).filter { !it.stale }
        return DriverUiState(
            profile = profile,
            position = tracked.position,
            status = if (signals.isEmpty()) DriverStatus.NoSignalData else DriverStatus.Active,
            intersectionName = matched.map.name,
            // A pedestrian's crosswalk has no stop line to be some way from.
            distanceToStopLineM = approach.distanceToStopLineM.roundToInt().takeIf { profile != SremProfile.PEDESTRIAN },
            signals = signals,
            intersections = intersections.map {
                if (it === matched) it.copy(highlightedLaneIds = approach.laneIds) else it
            },
        )
    }

    private fun ticker(): Flow<Long> = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(TICK_MS)
        }
    }

    private companion object {
        const val TICK_MS = 1_000L
    }
}
