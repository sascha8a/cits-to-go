package org.opentrafficmap.citstogo.ui.driver

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import org.opentrafficmap.citstogo.data.PhonePlacement
import org.opentrafficmap.citstogo.data.SessionRepository
import org.opentrafficmap.citstogo.data.UiPreferencesStore
import org.opentrafficmap.citstogo.intersection.ApproachTracker
import org.opentrafficmap.citstogo.intersection.DriverSignal
import org.opentrafficmap.citstogo.intersection.IntersectionKey
import org.opentrafficmap.citstogo.intersection.IntersectionSnapshot
import org.opentrafficmap.citstogo.intersection.ManualChoice
import org.opentrafficmap.citstogo.intersection.armOfLane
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

/** The arm the user pressed on the map, which the match is following until they leave it. */
internal data class ChosenArm(val intersection: IntersectionKey, val laneIds: Set<Int>)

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
    /** Set while the match is the arm the user pressed, not the one the matcher found. */
    val chosenArm: ChosenArm? = null,
)

/** A tap on the map. [serial] makes each tap count, even one that repeats the previous choice. */
private data class ChoiceRequest(val choice: ManualChoice?, val serial: Int)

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
    private var appliedChoiceSerial = 0
    private val choices = MutableStateFlow(ChoiceRequest(null, 0))

    val state: StateFlow<DriverUiState> = combine(
        repository.intersections,
        position,
        preferences.state.map { it.vehicleProfile to (it.phonePlacement == PhonePlacement.Unset) },
        ticker(),
        choices,
    ) { snapshots, fix, (profile, ask), nowMs, choice ->
        compute(snapshots, fix, profile, nowMs, choice).copy(askPlacement = ask)
    }
        .flowOn(Dispatchers.Default)
        .screenState(viewModelScope, waiting(preferences.value.vehicleProfile, emptyList()))

    /** The screen is in front of the user until the returned handle is closed. */
    fun startViewing(): AutoCloseable = viewing()

    fun choosePlacement(placement: PhonePlacement) = preferences.setPhonePlacement(placement, preferences.value.vehicleProfile)

    /**
     * A press on the lane [laneId] of the intersection named [intersection] (its key as text). Pressing the arm that is
     * already chosen, or a lane that cannot be chosen, returns to automatic.
     */
    fun onLaneTap(intersection: String, laneId: Int) {
        val current = state.value
        val map = current.intersections.firstOrNull { it.map.key.toString() == intersection }?.map ?: return
        val chosen = current.chosenArm
        val again = chosen != null && chosen.intersection == map.key && laneId in chosen.laneIds
        val selectable = armOfLane(map, current.profile, laneId) != null
        request(if (again || !selectable) null else ManualChoice(map.key, laneId))
    }

    /** A press beside every lane, or on the "Manual" chip: back to automatic matching. */
    fun clearChoice() = request(null)

    private fun request(choice: ManualChoice?) = choices.update { ChoiceRequest(choice, it.serial + 1) }

    private fun waiting(profile: SremProfile, intersections: List<DriverIntersection>) =
        DriverUiState(profile, null, DriverStatus.WaitingForPosition, null, null, emptyList(), intersections)

    private fun compute(
        snapshots: List<IntersectionSnapshot>,
        fix: DevicePosition?,
        profile: SremProfile,
        nowMs: Long,
        choice: ChoiceRequest,
    ): DriverUiState {
        if (trackedProfile != profile) {
            // A different lane type may apply to the same spot.
            trackedProfile = profile
            tracker.clear()
        }
        if (choice.serial != appliedChoiceSerial) {
            appliedChoiceSerial = choice.serial
            tracker.choose(choice.choice)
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
            chosenArm = if (tracked.manual) ChosenArm(matched.map.key, approach.laneIds) else null,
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
