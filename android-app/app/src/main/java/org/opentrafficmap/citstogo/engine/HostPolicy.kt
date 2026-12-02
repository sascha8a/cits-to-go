package org.opentrafficmap.citstogo.engine

import org.opentrafficmap.citstogo.data.SourceState

internal enum class ForegroundWork { None, ConnectedDevice, LocationAndDevice, Replay }

internal data class HostPolicy(val work: ForegroundWork, val awake: Boolean, val keepService: Boolean) {
    companion object {
        fun forSession(source: SourceState, deviceEligible: Boolean, camEnabled: Boolean, writerBusy: Boolean): HostPolicy {
            val work = when {
                source.replaying -> ForegroundWork.Replay
                source.connected && deviceEligible && camEnabled -> ForegroundWork.LocationAndDevice
                source is SourceState.Live && deviceEligible -> ForegroundWork.ConnectedDevice
                else -> ForegroundWork.None
            }
            return HostPolicy(work, source.replaying || source.connected && deviceEligible, source.active || writerBusy)
        }
    }
}
