package org.opentrafficmap.citstogo.ui.debug

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.gnss.FilterKind
import org.opentrafficmap.citstogo.gnss.PotiDebugOptions
import org.opentrafficmap.citstogo.ui.settings.SettingToggleRow
import java.util.Locale

/** Switches for the parts of the PoTi node, and the recording and replay used to tune them. */
@Composable
internal fun PotiDebugSection(state: PotiDebugUiState, onAction: (PotiDebugAction) -> Unit, onExport: () -> Unit) {
    val options = state.options
    fun change(new: PotiDebugOptions) = onAction(PotiDebugAction.SetOptions(new))
    val locale = LocalConfiguration.current.locales[0]

    DebugSection(stringResource(R.string.poti_debug_title)) {
        Text(
            stringResource(R.string.poti_debug_intro),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
        LiveValues(state, locale)

        HorizontalDivider()
        Text(stringResource(R.string.poti_filter_title), style = MaterialTheme.typography.titleSmall)
        SettingToggleRow(
            title = stringResource(R.string.poti_filter_ekf),
            description = stringResource(R.string.poti_filter_ekf_description),
            checked = options.filter == FilterKind.Ekf,
            onCheckedChange = { change(options.copy(filter = if (it) FilterKind.Ekf else FilterKind.ConstantVelocity)) },
            tag = "poti_filter_ekf",
        )
        val ekf = options.filter == FilterKind.Ekf
        SettingToggleRow(
            title = stringResource(R.string.poti_use_gyro),
            description = stringResource(R.string.poti_use_gyro_description),
            checked = options.useGyro,
            onCheckedChange = { change(options.copy(useGyro = it)) },
            enabled = ekf,
        )
        SettingToggleRow(
            title = stringResource(R.string.poti_use_accelerometer),
            description = stringResource(R.string.poti_use_accelerometer_description),
            checked = options.useAccelerometer,
            onCheckedChange = { change(options.copy(useAccelerometer = it)) },
            enabled = ekf,
        )
        SettingToggleRow(
            title = stringResource(R.string.poti_use_compass),
            description = stringResource(R.string.poti_use_compass_description),
            checked = options.useCompass,
            onCheckedChange = { change(options.copy(useCompass = it)) },
            enabled = ekf,
        )
        SettingToggleRow(
            title = stringResource(R.string.poti_use_course),
            description = stringResource(R.string.poti_use_course_description),
            checked = options.useGnssCourse,
            onCheckedChange = { change(options.copy(useGnssCourse = it)) },
            enabled = ekf,
        )
        SettingToggleRow(
            title = stringResource(R.string.poti_use_walking),
            description = stringResource(R.string.poti_use_walking_description),
            checked = options.useWalkingAxis,
            onCheckedChange = { change(options.copy(useWalkingAxis = it)) },
            enabled = ekf,
        )
        SettingToggleRow(
            title = stringResource(R.string.poti_use_speed),
            description = stringResource(R.string.poti_use_speed_description),
            checked = options.useGnssSpeed,
            onCheckedChange = { change(options.copy(useGnssSpeed = it)) },
            enabled = ekf,
        )
        SettingToggleRow(
            title = stringResource(R.string.poti_gate),
            description = stringResource(R.string.poti_gate_description),
            checked = options.gateEnabled,
            onCheckedChange = { change(options.copy(gateEnabled = it)) },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                stringResource(R.string.poti_gate_scale, String.format(locale, "%.2f", options.gateScale)),
                modifier = Modifier.padding(top = 12.dp),
            )
            Row {
                TextButton(
                    onClick = { change(options.copy(gateScale = (options.gateScale / GATE_STEP).coerceAtLeast(PotiDebugOptions.MIN_GATE_SCALE))) },
                    enabled = options.gateEnabled,
                ) { Text(stringResource(R.string.poti_gate_narrower)) }
                TextButton(
                    onClick = { change(options.copy(gateScale = (options.gateScale * GATE_STEP).coerceAtMost(PotiDebugOptions.MAX_GATE_SCALE))) },
                    enabled = options.gateEnabled,
                ) { Text(stringResource(R.string.poti_gate_wider)) }
            }
        }

        HorizontalDivider()
        Text(stringResource(R.string.poti_sources_title), style = MaterialTheme.typography.titleSmall)
        Text(
            stringResource(R.string.poti_sources_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
        SourceRow(R.string.poti_accept_fused, options.acceptFused) { change(options.copy(acceptFused = it)) }
        SourceRow(R.string.poti_accept_gnss, options.acceptGnss) { change(options.copy(acceptGnss = it)) }
        SourceRow(R.string.poti_accept_network, options.acceptNetwork) { change(options.copy(acceptNetwork = it)) }
        SourceRow(R.string.poti_accept_mock, options.acceptMock) { change(options.copy(acceptMock = it)) }

        HorizontalDivider()
        RecordingControls(state, onAction, onExport)
    }
}

@Composable
private fun LiveValues(state: PotiDebugUiState, locale: Locale) {
    val diagnostics = state.diagnostics
    val none = stringResource(R.string.poti_live_none)
    Text(stringResource(R.string.poti_live_title), style = MaterialTheme.typography.titleSmall)
    Text(
        stringResource(
            R.string.poti_live_values,
            when (state.activeFilter) {
                FilterKind.Raw -> stringResource(R.string.pipeline_gnss_raw)
                FilterKind.ConstantVelocity -> stringResource(R.string.pipeline_gnss_smoothed)
                FilterKind.Ekf -> stringResource(R.string.pipeline_gnss_ekf)
            },
            diagnostics?.nis?.let { String.format(locale, "%.1f", it) } ?: none,
            state.imuRateHz,
        ),
        style = MaterialTheme.typography.bodySmall,
    )
    Text(
        stringResource(
            R.string.poti_live_bias,
            diagnostics?.gyroBiasDegPerS?.let { String.format(locale, "%.3f", it) } ?: none,
            diagnostics?.misalignmentDeg?.let { String.format(locale, "%.0f°", it) } ?: none,
        ),
        style = MaterialTheme.typography.bodySmall,
    )
    Text(
        stringResource(
            R.string.poti_live_heading,
            diagnostics?.deviceYawDeg?.let { String.format(locale, "%.0f°", it) } ?: none,
            diagnostics?.misalignmentSigmaDeg?.let { String.format(locale, "%.0f°", it) } ?: none,
            if (diagnostics?.walking == true) String.format(locale, "%.1f Hz", diagnostics.stepRateHz) else none,
            diagnostics?.poseChanges ?: 0,
        ),
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun SourceRow(label: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingToggleRow(title = stringResource(label), description = "", checked = checked, onCheckedChange = onChange)
}

@Composable
private fun RecordingControls(state: PotiDebugUiState, onAction: (PotiDebugAction) -> Unit, onExport: () -> Unit) {
    val recording = state.recording
    Text(stringResource(R.string.poti_record_title), style = MaterialTheme.typography.titleSmall)
    Text(
        stringResource(R.string.poti_record_description),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.secondary,
    )
    if (recording != null) {
        Text(
            stringResource(R.string.poti_record_info, recording.fileName, recording.lines, recording.bytes / BYTES_PER_KB, recording.dropped),
            style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = { onAction(PotiDebugAction.StopRecording) }, modifier = Modifier.testTag("poti_record_stop")) {
            Text(stringResource(R.string.poti_record_stop))
        }
    } else {
        Button(
            onClick = { onAction(PotiDebugAction.StartRecording) },
            enabled = !state.replaying,
            modifier = Modifier.testTag("poti_record_start"),
        ) { Text(stringResource(R.string.poti_record_start)) }
    }
    if (!state.hasRecording) {
        Text(stringResource(R.string.poti_no_recording), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
    }
    OutlinedButton(onClick = onExport, enabled = state.hasRecording && recording == null) {
        Text(stringResource(R.string.poti_record_export))
    }

    HorizontalDivider()
    Text(stringResource(R.string.poti_replay_title), style = MaterialTheme.typography.titleSmall)
    Text(
        stringResource(R.string.poti_replay_description),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.secondary,
    )
    if (state.replaying) {
        Text(stringResource(R.string.poti_replay_running), style = MaterialTheme.typography.bodySmall)
        Button(onClick = { onAction(PotiDebugAction.StopReplay) }) { Text(stringResource(R.string.poti_replay_stop)) }
    } else {
        val canReplay = state.hasRecording && recording == null
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onAction(PotiDebugAction.Replay(1.0)) }, enabled = canReplay) {
                Text(stringResource(R.string.poti_replay_start))
            }
            OutlinedButton(onClick = { onAction(PotiDebugAction.Replay(FAST_REPLAY)) }, enabled = canReplay) {
                Text(stringResource(R.string.poti_replay_fast))
            }
        }
    }
}

private const val GATE_STEP = 1.5
private const val BYTES_PER_KB = 1024L
private const val FAST_REPLAY = 10.0
