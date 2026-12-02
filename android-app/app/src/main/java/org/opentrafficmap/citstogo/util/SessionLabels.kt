package org.opentrafficmap.citstogo.util

import android.content.Context
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.data.*

internal fun Context.sourceLabel(source: SourceState): String = when (source) {
    SourceState.Idle -> getString(R.string.session_stopped)
    is SourceState.Live -> when (val link = source.link) {
        LinkState.WaitingForDevice -> getString(R.string.session_wait_device, source.intent.mode.label)
        LinkState.WaitingForPermission -> getString(R.string.session_wait_permission, source.intent.mode.label)
        is LinkState.Opening -> getString(R.string.session_opening, source.intent.mode.label)
        is LinkState.Connected -> getString(R.string.session_connected, link.description)
        is LinkState.Retry -> getString(R.string.session_retry, source.intent.mode.label)
    }
    is SourceState.Replay -> getString(when (source.phase) {
        ReplayPhase.Opening -> R.string.replay_opening
        ReplayPhase.Playing -> R.string.replay_playing
        ReplayPhase.Complete -> R.string.replay_complete
        ReplayPhase.Failed -> R.string.replay_failed
    })
}

internal fun Context.brokerLabel(phase: BrokerPhase): String = getString(when (phase) {
    BrokerPhase.Disabled -> R.string.broker_disabled
    BrokerPhase.Connecting -> R.string.broker_connecting
    BrokerPhase.Connected -> R.string.broker_connected
    BrokerPhase.Reconnecting -> R.string.broker_reconnecting
})

internal fun Context.recordingLabel(recording: RecordingState): String? {
    val label = when {
        recording.armed -> R.string.recording_armed
        else -> when (recording.writer.phase) {
            WriterPhase.Opening -> R.string.recording_opening
            WriterPhase.Recording -> R.string.recording_active
            WriterPhase.Finalizing -> R.string.recording_finalizing
            WriterPhase.Failed -> R.string.recording_failed
            WriterPhase.Stopped -> return null
        }
    }
    return getString(label)
}
