package org.opentrafficmap.citstogo.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** The phone's latest position, shared by the map and the intersection view. Fed by the Activity's location listener. */
internal class DevicePositionStore {
    private val mutablePosition = MutableStateFlow<DevicePosition?>(null)
    val position: StateFlow<DevicePosition?> = mutablePosition.asStateFlow()

    /** Keeps [candidate] if it is at least as new, or more accurate, than the current fix. */
    fun update(candidate: DevicePosition) = mutablePosition.update { previous ->
        val accuracy = candidate.accuracyM
        if (previous == null || candidate.timeMs >= previous.timeMs ||
            (accuracy != null && (previous.accuracyM == null || accuracy < previous.accuracyM))
        ) candidate else previous
    }
}
