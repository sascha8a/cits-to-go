package org.opentrafficmap.citstogo.util

import android.content.Context
import android.os.SystemClock
import androidx.annotation.StringRes
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.data.*
import org.opentrafficmap.citstogo.transport.LinkFailure

@StringRes
internal fun LinkFailure.labelRes(): Int = when (this) {
    LinkFailure.NoDevice -> R.string.link_cause_no_device
    LinkFailure.PermissionDenied -> R.string.link_cause_permission
    LinkFailure.OpenDenied -> R.string.link_cause_open
    LinkFailure.InterfaceBusy -> R.string.link_cause_busy
    LinkFailure.NotSerial -> R.string.link_cause_not_serial
    LinkFailure.BluetoothUnavailable -> R.string.link_cause_bluetooth
    LinkFailure.NoCtgData -> R.string.link_cause_no_data
    LinkFailure.DeviceResetting -> R.string.link_cause_resetting
    LinkFailure.Silent -> R.string.link_cause_silent
    LinkFailure.IoError -> R.string.link_cause_io
}

/** [nowElapsedMs] is the SystemClock.elapsedRealtime() the remaining retry time is counted from. */
internal fun Context.sourceLabel(source: SourceState, nowElapsedMs: Long = SystemClock.elapsedRealtime()): String = when (source) {
    SourceState.Idle -> getString(R.string.session_stopped)
    is SourceState.Live -> when (val link = source.link) {
        LinkState.WaitingForDevice -> getString(R.string.session_wait_device, source.intent.mode.label)
        is LinkState.WaitingForPermission -> getString(R.string.session_wait_permission, source.intent.mode.label)
        is LinkState.Opening -> getString(R.string.session_opening, source.intent.mode.label)
        is LinkState.Connected ->
            if (link.verified) getString(R.string.session_receiving, link.description)
            else getString(R.string.session_checking)
        is LinkState.Retry -> link.giveUpAtElapsedMs?.let { giveUpAt ->
            getString(
                R.string.session_retry, source.intent.mode.label,
                ((giveUpAt - nowElapsedMs + 999) / 1000).coerceAtLeast(0).toInt(),
                getString(link.cause.labelRes()),
            )
        } ?: getString(R.string.session_retry_no_limit, source.intent.mode.label, getString(link.cause.labelRes()))
        is LinkState.Failed -> getString(R.string.link_failed, getString(link.cause.labelRes()))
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
