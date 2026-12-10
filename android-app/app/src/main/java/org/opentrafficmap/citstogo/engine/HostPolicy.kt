package org.opentrafficmap.citstogo.engine

import org.opentrafficmap.citstogo.data.SourceState

internal enum class ForegroundWork { None, ConnectedDevice, Location, LocationAndDevice, Replay }

internal data class HostPolicy(val work: ForegroundWork, val awake: Boolean, val keepService: Boolean) {
    companion object {
        fun forSession(
            source: SourceState,
            deviceEligible: Boolean,
            camEnabled: Boolean,
            writerBusy: Boolean,
            positionRecording: Boolean = false,
        ): HostPolicy {
            val work = when {
                source.replaying -> ForegroundWork.Replay
                source.connected && deviceEligible && (camEnabled || positionRecording) -> ForegroundWork.LocationAndDevice
                // Without the location type Android withholds fixes as soon as the screen goes off.
                positionRecording -> ForegroundWork.Location
                source is SourceState.Live && deviceEligible -> ForegroundWork.ConnectedDevice
                else -> ForegroundWork.None
            }
            // Recording also stays awake, or the motion sensors stop with the screen.
            return HostPolicy(
                work,
                awake = positionRecording || source.replaying || source.connected && deviceEligible,
                keepService = positionRecording || source.active || writerBusy,
            )
        }
    }
}
