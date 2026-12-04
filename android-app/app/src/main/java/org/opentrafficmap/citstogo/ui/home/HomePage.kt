package org.opentrafficmap.citstogo.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.os.SystemClock
import kotlinx.coroutines.delay
import org.opentrafficmap.citstogo.util.sourceLabel
import org.opentrafficmap.citstogo.util.brokerLabel
import org.opentrafficmap.citstogo.util.recordingLabel
import org.opentrafficmap.citstogo.data.*
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.ui.HomeUiState
import org.opentrafficmap.citstogo.ui.theme.CitsTheme
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.ui.components.VehicleProfileIcon
import org.opentrafficmap.citstogo.ui.components.rememberPacketRate

@Composable
internal fun HomePage(
    state: HomeUiState,
    onSelectDevice: (String) -> Unit,
    onSourceChange: (PacketSource) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onStartPcap: () -> Unit,
    onStopPcap: () -> Unit,
    onStartReplay: () -> Unit,
    onStopReplay: () -> Unit,
    onOpenDiscoveredStations: () -> Unit,
    onOpenVehicleProfile: () -> Unit,
) {
    val status = state.runtime
    val packetsPerSecond = rememberPacketRate(status.capture.packets, status.source.active)
    HomeStatusBanner(status, onRetry)
    state.vehicleProfile?.let { HomeVehicleProfile(it, state.reportsTrailer, status.tx.camEnabled, onOpenVehicleProfile) }
    Text(stringResource(R.string.home_source_title), fontSize = 20.sp, fontWeight = FontWeight.Medium)
    SourceTabs(
        selected = state.source,
        locked = status.source.active,
        onSourceChange = onSourceChange,
        onRefresh = onRefresh,
    )
    if (usbSelectorVisible(state.devices, state.source, status.source.active)) {
        UsbDeviceSelector(state.devices, state.selectedDeviceName, onSelectDevice)
    }
    HomeActions(state.source, status, onStart, onStop, onStartPcap, onStopPcap, onStartReplay, onStopReplay)
    LocalContext.current.recordingLabel(status.recording)?.let { Text(it) }
    status.recording.writer.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    status.publisher.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (status.recording.writer.dropped > 0) Text("PCAP frames lost: ${status.recording.writer.dropped}", color = MaterialTheme.colorScheme.error)
    HomeMetrics(status, packetsPerSecond, onOpenDiscoveredStations)
}

internal const val HOME_RETRY_TAG = "home_retry"

@Composable
internal fun HomeStatusBanner(status: SessionRuntime, onRetry: () -> Unit) {
    val context = LocalContext.current
    val link = (status.source as? SourceState.Live)?.link
    // Counts the remaining retry time down; the link state itself does not change while polling.
    val now by produceState(SystemClock.elapsedRealtime(), link) {
        value = SystemClock.elapsedRealtime()
        while (link is LinkState.Retry) {
            delay(1_000)
            value = SystemClock.elapsedRealtime()
        }
    }
    val sourceLabel = context.sourceLabel(status.source, now)
    val detail = "$sourceLabel | ${context.brokerLabel(status.publisher.phase)}"
    // An open port is not yet a capture: only a valid frame shows that a receiver is behind it.
    val verified = (link as? LinkState.Connected)?.verified == true
    val receiving = verified || (status.source as? SourceState.Replay)?.phase == ReplayPhase.Playing
    val failed = link is LinkState.Failed
    val bannerColor = when {
        receiving -> CitsTheme.colors.success
        failed -> MaterialTheme.colorScheme.errorContainer
        else -> CitsTheme.colors.secondaryVariant
    }
    val bannerInk = when {
        receiving -> CitsTheme.colors.onSuccess
        failed -> MaterialTheme.colorScheme.onErrorContainer
        else -> CitsTheme.colors.onSecondaryVariant
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = bannerColor),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 15.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                when {
                    verified -> stringResource(R.string.capture_active)
                    status.source == SourceState.Idle -> stringResource(R.string.capture_stopped)
                    else -> sourceLabel
                },
                color = bannerInk,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(detail, color = bannerInk.copy(alpha = .9f), fontSize = 14.sp)
            if (link is LinkState.Retry || failed) {
                OutlinedButton(
                    onClick = onRetry,
                    modifier = Modifier.heightIn(min = 48.dp).testTag(HOME_RETRY_TAG),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = bannerInk),
                ) { Text(stringResource(R.string.link_retry_now)) }
            }
        }
    }
}

@Composable
private fun SourceTabs(
    selected: PacketSource,
    locked: Boolean,
    onSourceChange: (PacketSource) -> Unit,
    onRefresh: () -> Unit,
) {
    val buttonCount = PacketSource.entries.size
    SingleChoiceSegmentedButtonRow(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        PacketSource.entries.forEachIndexed { index, source ->
            val isSelected = source == selected
            val shape: Shape = when {
                buttonCount == 1 -> RoundedCornerShape(8.dp)
                index == 0 -> RoundedCornerShape(8.dp, 0.dp, 0.dp, 8.dp)
                index == buttonCount - 1 -> RoundedCornerShape(0.dp, 8.dp, 8.dp, 0.dp)
                else -> RoundedCornerShape(0.dp)
            }
            SegmentedButton(
                selected = isSelected,
                onClick = {
                    onSourceChange(source)
                    if (source == PacketSource.USB) onRefresh()
                },
                enabled = !locked,
                shape = shape,
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = MaterialTheme.colorScheme.primary,
                    activeContentColor = MaterialTheme.colorScheme.onPrimary,
                    inactiveContainerColor = Color.Transparent,
                    inactiveContentColor = MaterialTheme.colorScheme.secondary,
                    disabledActiveContainerColor = MaterialTheme.colorScheme.outlineVariant,
                    disabledActiveContentColor = CitsTheme.colors.disabled,
                    disabledInactiveContainerColor = Color.Transparent,
                    disabledInactiveContentColor = CitsTheme.colors.disabled,
                ),
                icon = {
                    Icon(
                        imageVector = when (source) {
                            PacketSource.USB -> Icons.Rounded.Usb
                            PacketSource.BLUETOOTH -> Icons.Rounded.Bluetooth
                            PacketSource.PCAP -> Icons.Rounded.Description
                        },
                        contentDescription = null,
                        modifier = Modifier.size(SegmentedButtonDefaults.IconSize),
                    )
                },
                label = {
                    Text(
                        stringResource(
                            when (source) {
                                PacketSource.USB -> R.string.home_source_usb
                                PacketSource.BLUETOOTH -> R.string.home_source_bluetooth
                                PacketSource.PCAP -> R.string.home_source_pcap
                            },
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

@Composable
private fun HomeActions(
    source: PacketSource,
    status: SessionRuntime,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onStartPcap: () -> Unit,
    onStopPcap: () -> Unit,
    onStartReplay: () -> Unit,
    onStopReplay: () -> Unit,
) {
    if (source == PacketSource.PCAP) {
        val replaying = status.source.replaying
        HomeActionButton(
            label = stringResource(if (replaying) R.string.home_stop_replay else R.string.home_replay),
            enabled = replaying || !status.source.active,
            onClick = if (replaying) onStopReplay else onStartReplay,
            stopping = replaying,
        )
        return
    }
    HomeActionButton(
        label = stringResource(if (status.source.active) R.string.home_stop else R.string.home_start),
        enabled = !status.source.replaying,
        onClick = if (status.source.active) onStop else onStart,
        stopping = status.source.active,
    )
    HomeActionButton(
        label = when {
            status.recording.armed -> "Disarm recording"
            status.recording.canStop -> "Stop recording"
            !status.source.active -> "Arm PCAP recording"
            else -> "Record PCAP"
        },
        enabled = status.recording.canStop || !status.source.replaying,
        onClick = if (status.recording.canStop) onStopPcap else onStartPcap,
        stopping = status.recording.canStop,
        actionColor = true,
    )
}

@Composable
private fun HomeActionButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    stopping: Boolean = false,
    actionColor: Boolean = false,
) {
    val containerColor = when {
        stopping -> MaterialTheme.colorScheme.error
        actionColor -> CitsTheme.colors.infoVariant
        else -> MaterialTheme.colorScheme.primary
    }
    val contentColor = when {
        stopping -> MaterialTheme.colorScheme.onError
        actionColor -> CitsTheme.colors.onInfoVariant
        else -> MaterialTheme.colorScheme.onPrimary
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = RoundedCornerShape(7.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            disabledContainerColor = MaterialTheme.colorScheme.outlineVariant,
            disabledContentColor = CitsTheme.colors.disabled,
        ),
    ) { Text(label, fontSize = 14.sp) }
}

@Composable
private fun HomeMetrics(
    status: SessionRuntime,
    packetsPerSecond: Double,
    onOpenDiscoveredStations: () -> Unit,
) {
    val metrics = listOf(
        HomeMetric("Packets", status.capture.packets, String.format(java.util.Locale.US, "%.1f", packetsPerSecond)),
        HomeMetric("Published", status.publisher.published),
        HomeMetric("Queued", status.publisher.queued),
        HomeMetric("PCAP", status.recording.writer.written),
        HomeMetric("Discovered", status.capture.discoveredDevices, onClick = onOpenDiscoveredStations),
        HomeMetric("Truncated", status.capture.truncated),
    )
    metrics.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { metric -> HomeMetricCard(metric, Modifier.weight(1f)) }
        }
    }
}

/**
 * The vehicle profile that CAMs and SREMs go out with, its icon with the [trailer] when it has one; the card opens the
 * CAM Broadcast page to change it.
 */
@Composable
private fun HomeVehicleProfile(profile: SremProfile, trailer: Boolean, camEnabled: Boolean, onOpen: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.vehicle_profile_choose), onClick = onOpen),
        shape = RoundedCornerShape(7.dp),
        border = BorderStroke(1.dp, CitsTheme.colors.borderActive),
        colors = CardDefaults.cardColors(containerColor = CitsTheme.colors.card),
    ) {
        Row(Modifier.padding(horizontal = 11.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            VehicleProfileIcon(profile, trailer, size = 40.dp)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
            ) {
                Text(
                    stringResource(R.string.vehicle_profile_label),
                    color = MaterialTheme.colorScheme.secondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(profile.displayName, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                Text(
                    stringResource(if (camEnabled) R.string.vehicle_profile_cam_on else R.string.vehicle_profile_cam_off),
                    color = MaterialTheme.colorScheme.secondary,
                    fontSize = 12.sp,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/**
 * One tile of the home metric grid. [onClick] marks a tile that opens another page, which the card
 * then shows with a trailing arrow.
 */
private data class HomeMetric(
    val label: String,
    val value: Long,
    val detail: String? = null,
    val onClick: (() -> Unit)? = null,
)

@Composable
private fun HomeMetricCard(metric: HomeMetric, modifier: Modifier = Modifier) {
    val clickable = metric.onClick != null
    Card(
        modifier = modifier.then(
            if (metric.onClick != null) Modifier.clickable(onClickLabel = "Show discovered stations", onClick = metric.onClick)
            else Modifier,
        ),
        shape = RoundedCornerShape(7.dp),
        border = if (clickable) BorderStroke(1.dp, CitsTheme.colors.borderActive) else null,
        colors = CardDefaults.cardColors(containerColor = CitsTheme.colors.card),
    ) {
        Column(
            Modifier.padding(horizontal = 11.dp, vertical = 15.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    metric.label,
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.secondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                if (metric.detail != null) {
                    Text("Packets/s", color = MaterialTheme.colorScheme.secondary, fontSize = 10.sp)
                }
                if (clickable) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Text(
                    metric.value.toString(),
                    modifier = Modifier.weight(1f),
                    fontSize = 22.sp,
                    lineHeight = 25.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (metric.detail != null) {
                    Text(metric.detail, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}
