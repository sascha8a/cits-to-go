package org.opentrafficmap.citstogo

import android.hardware.usb.UsbDevice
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
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import org.opentrafficmap.citstogo.util.sourceLabel
import org.opentrafficmap.citstogo.util.brokerLabel
import org.opentrafficmap.citstogo.util.recordingLabel
import org.opentrafficmap.citstogo.data.*
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.bridge.ConnectionMode

@Composable
fun HomePage(
    devices: List<UsbDevice>,
    selectedDeviceName: String?,
    onSelectDevice: (String) -> Unit,
    connectionMode: ConnectionMode,
    onConnectionModeChange: (ConnectionMode) -> Unit,
    status: SessionRuntime,
    onRefresh: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onStartPcap: () -> Unit,
    onStopPcap: () -> Unit,
    onStartReplay: () -> Unit,
    onStopReplay: () -> Unit,
    onOpenDiscoveredStations: () -> Unit,
    vehicleProfile: SremProfile?,
    vehicleProfileTrailer: Boolean,
    onOpenVehicleProfile: () -> Unit,
) {
    val packetsPerSecond = rememberPacketRate(status.capture.packets, status.source.active)
    HomeStatusBanner(status)
    vehicleProfile?.let { HomeVehicleProfile(it, vehicleProfileTrailer, status.tx.camEnabled, onOpenVehicleProfile) }
    Text("Connection", fontSize = 20.sp, fontWeight = FontWeight.Medium)
    ConnectionTabs(
        selectedMode = connectionMode,
        locked = status.source.active,
        onModeChange = onConnectionModeChange,
        onRefresh = onRefresh,
    )
    ConnectionDeviceList(devices, selectedDeviceName, connectionMode, status, onSelectDevice)
    HomeActions(status, onStart, onStop, onStartPcap, onStopPcap, onStartReplay, onStopReplay)
    LocalContext.current.recordingLabel(status.recording)?.let { Text(it) }
    status.recording.writer.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    status.publisher.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (status.recording.writer.dropped > 0) Text("PCAP frames lost: ${status.recording.writer.dropped}", color = MaterialTheme.colorScheme.error)
    HomeMetrics(status, packetsPerSecond, onOpenDiscoveredStations)
}

@Composable
private fun HomeStatusBanner(status: SessionRuntime) {
    val context = LocalContext.current
    val sourceLabel = context.sourceLabel(status.source)
    val detail = "$sourceLabel | ${context.brokerLabel(status.publisher.phase)}"
    val receiving = status.source.connected || (status.source as? SourceState.Replay)?.phase == ReplayPhase.Playing
    val bannerColor = if (receiving) {
        Color(ContextCompat.getColor(context, R.color.success))
    } else {
        Color(ContextCompat.getColor(context, R.color.secondary_variant))
    }
    val bannerInk = if (receiving) {
        Color(ContextCompat.getColor(context, R.color.on_success))
    } else {
        Color(ContextCompat.getColor(context, R.color.on_secondary_variant))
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
                    status.source.connected -> stringResource(R.string.capture_active)
                    status.source == SourceState.Idle -> stringResource(R.string.capture_stopped)
                    else -> sourceLabel
                },
                color = bannerInk,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(detail, color = bannerInk.copy(alpha = .9f), fontSize = 14.sp)
        }
    }
}

@Composable
private fun ConnectionTabs(
    selectedMode: ConnectionMode,
    locked: Boolean,
    onModeChange: (ConnectionMode) -> Unit,
    onRefresh: () -> Unit,
) {
    val context = LocalContext.current
    val buttonCount = ConnectionMode.entries.size
    SingleChoiceSegmentedButtonRow(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        ConnectionMode.entries.forEachIndexed { index, mode ->
            val isSelected = mode == selectedMode
            val shape: Shape = when {
                buttonCount == 1 -> RoundedCornerShape(8.dp)
                index == 0 -> RoundedCornerShape(8.dp, 0.dp, 0.dp, 8.dp)
                index == buttonCount - 1 -> RoundedCornerShape(0.dp, 8.dp, 8.dp, 0.dp)
                else -> RoundedCornerShape(0.dp)
            }
            SegmentedButton(
                selected = isSelected,
                onClick = {
                    onModeChange(mode)
                    if (mode == ConnectionMode.USB) onRefresh()
                },
                enabled = !locked,
                shape = shape,
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = Color(ContextCompat.getColor(context, R.color.primary)),
                    activeContentColor = Color(ContextCompat.getColor(context, R.color.on_primary)),
                    inactiveContainerColor = Color.Transparent,
                    inactiveContentColor = Color(ContextCompat.getColor(context, R.color.secondary)),
                    disabledActiveContainerColor = Color(ContextCompat.getColor(context, R.color.divider)),
                    disabledActiveContentColor = Color(ContextCompat.getColor(context, R.color.disabled)),
                    disabledInactiveContainerColor = Color.Transparent,
                    disabledInactiveContentColor = Color(ContextCompat.getColor(context, R.color.disabled)),
                ),
                icon = {
                    Icon(
                        imageVector = if (mode == ConnectionMode.USB) Icons.Rounded.Usb else Icons.Rounded.Bluetooth,
                        contentDescription = null,
                        modifier = Modifier.size(SegmentedButtonDefaults.IconSize),
                    )
                },
                label = { Text(mode.label) },
            )
        }
    }
}

@Composable
private fun ConnectionDeviceList(
    devices: List<UsbDevice>,
    selectedDeviceName: String?,
    connectionMode: ConnectionMode,
    status: SessionRuntime,
    onSelectDevice: (String) -> Unit,
) {
    if (connectionMode == ConnectionMode.USB && !status.source.active && devices.isNotEmpty() && selectedDeviceName == null) {
        devices.forEach { device ->
            TextButton(onClick = { onSelectDevice(device.deviceName) }, modifier = Modifier.fillMaxWidth()) {
                Text(deviceName(device))
            }
        }
    }
}

@Composable
private fun HomeActions(
    status: SessionRuntime,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onStartPcap: () -> Unit,
    onStopPcap: () -> Unit,
    onStartReplay: () -> Unit,
    onStopReplay: () -> Unit,
) {
    HomeActionButton(
        label = if (status.source.active) "Stop" else "Start",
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
    HomeActionButton(
        label = if (status.source.replaying) "Stop replay" else "Replay PCAP",
        enabled = status.source.replaying || !status.source.active,
        onClick = if (status.source.replaying) onStopReplay else onStartReplay,
        replay = true,
        stopping = status.source.replaying,
        actionColor = true,
    )
}

@Composable
private fun HomeActionButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    replay: Boolean = false,
    stopping: Boolean = false,
    actionColor: Boolean = false,
) {
    val context = LocalContext.current
    val containerColor = when {
        stopping -> Color(ContextCompat.getColor(context, R.color.error))
        actionColor -> Color(ContextCompat.getColor(context, R.color.info_variant))
        else -> MaterialTheme.colorScheme.primary
    }
    val contentColor = when {
        stopping -> Color(ContextCompat.getColor(context, R.color.on_error))
        actionColor -> Color(ContextCompat.getColor(context, R.color.on_info_variant))
        else -> Color(ContextCompat.getColor(context, R.color.on_primary))
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = RoundedCornerShape(7.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            disabledContainerColor = Color(ContextCompat.getColor(context, R.color.divider)),
            disabledContentColor = Color(ContextCompat.getColor(context, R.color.disabled)),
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
    val context = LocalContext.current
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.vehicle_profile_choose), onClick = onOpen),
        shape = RoundedCornerShape(7.dp),
        border = BorderStroke(1.dp, Color(ContextCompat.getColor(context, R.color.border_active))),
        colors = CardDefaults.cardColors(containerColor = Color(ContextCompat.getColor(context, R.color.card))),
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
    val context = LocalContext.current
    val clickable = metric.onClick != null
    Card(
        modifier = modifier.then(
            if (metric.onClick != null) Modifier.clickable(onClickLabel = "Show discovered stations", onClick = metric.onClick)
            else Modifier,
        ),
        shape = RoundedCornerShape(7.dp),
        border = if (clickable) BorderStroke(1.dp, Color(ContextCompat.getColor(context, R.color.border_active))) else null,
        colors = CardDefaults.cardColors(containerColor = Color(ContextCompat.getColor(context, R.color.card))),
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

private fun deviceName(device: UsbDevice): String =
    listOfNotNull(device.manufacturerName, device.productName).joinToString(" ").ifBlank { device.deviceName }
