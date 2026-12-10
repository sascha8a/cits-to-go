package org.opentrafficmap.citstogo.ui.settings

import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import org.opentrafficmap.citstogo.data.PhonePlacement
import org.opentrafficmap.citstogo.data.MqttSettingsEdit
import org.opentrafficmap.citstogo.data.ReconnectSettingsEdit
import org.opentrafficmap.citstogo.data.SettingsEdit
import org.opentrafficmap.citstogo.ui.SettingsAction
import org.opentrafficmap.citstogo.ui.SettingsUiState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.opentrafficmap.citstogo.cam.VehicleDimensions
import org.opentrafficmap.citstogo.livemap.MapHistoryDays
import org.opentrafficmap.citstogo.ui.theme.CitsTheme
import org.opentrafficmap.citstogo.ui.components.DisabledContentAlpha
import org.opentrafficmap.citstogo.ui.components.citsSwitchColors

@Composable
internal fun SettingsPage(
    state: SettingsUiState,
    bridgeRunning: Boolean,
    enrollment: EnrollmentState,
    onAction: (SettingsAction) -> Unit,
) {
    var draftMqttUri by rememberSaveable(state.mqttUri) { mutableStateOf(state.mqttUri) }
    var draftNodeId by rememberSaveable(state.nodeId) { mutableStateOf(state.nodeId) }
    var draftMaxQueueLength by rememberSaveable(state.queueLength) { mutableStateOf(state.queueLength) }
    var draftMaxQueueAgeSeconds by rememberSaveable(state.queueAgeSeconds) { mutableStateOf(state.queueAgeSeconds) }
    var draftSremProfile by rememberSaveable(state.vehicleProfile) { mutableStateOf(state.vehicleProfile) }
    val storedDimensions = VehicleDimensions.of(draftSremProfile, state.vehicleDimensions)
    var draftLength by rememberSaveable(draftSremProfile, storedDimensions) {
        mutableStateOf(VehicleDimensions.formatMeters(storedDimensions.lengthDm))
    }
    var draftWidth by rememberSaveable(draftSremProfile, storedDimensions) {
        mutableStateOf(VehicleDimensions.formatMeters(storedDimensions.widthDm))
    }
    var draftTrailer by rememberSaveable(draftSremProfile, storedDimensions) { mutableStateOf(storedDimensions.trailer) }
    var draftMapStationTimeoutSeconds by rememberSaveable(state.mapStationTimeoutSeconds) {
        mutableStateOf(state.mapStationTimeoutSeconds.toString())
    }
    var draftRetryIntervalSeconds by rememberSaveable(state.retryIntervalSeconds) {
        mutableStateOf(state.retryIntervalSeconds.toString())
    }
    var draftGiveUpSeconds by rememberSaveable(state.giveUpSeconds) { mutableStateOf(state.giveUpSeconds.toString()) }
    // "All days" is shown as an empty field.
    var draftMapHistoryDays by rememberSaveable(state.mapHistoryDays) {
        mutableStateOf(if (state.mapHistoryDays == MapHistoryDays.ALL) "" else state.mapHistoryDays.toString())
    }

    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        MqttCard(
            mqttUri = draftMqttUri,
            onMqttUriChange = { draftMqttUri = it },
            mqttEnabled = state.mqttEnabled,
            onMqttEnabledChange = { onAction(SettingsAction.SetMqttEnabled(it)) },
            nodeId = draftNodeId,
            onNodeIdChange = { draftNodeId = it },
            maxQueueLength = draftMaxQueueLength,
            onMaxQueueLengthChange = { draftMaxQueueLength = it },
            maxQueueAgeSeconds = draftMaxQueueAgeSeconds,
            onMaxQueueAgeSecondsChange = { draftMaxQueueAgeSeconds = it },
        )

        VehicleTypeCard(
            sremProfile = draftSremProfile,
            onSremProfileChange = { draftSremProfile = it },
            length = draftLength,
            onLengthChange = { draftLength = it },
            width = draftWidth,
            onWidthChange = { draftWidth = it },
            trailer = draftTrailer,
            onTrailerChange = { draftTrailer = it },
            // Takes effect at once; the suggestion follows the profile being picked.
            placement = state.phonePlacement.takeIf { draftSremProfile == state.vehicleProfile && it != PhonePlacement.Unset }
                ?: PhonePlacement.defaultFor(draftSremProfile),
            onPlacementChange = { onAction(SettingsAction.SetPhonePlacement(it, draftSremProfile)) },
        )

        MapCard(
            stationTimeoutSeconds = draftMapStationTimeoutSeconds,
            onStationTimeoutSecondsChange = { draftMapStationTimeoutSeconds = it },
            historyDays = draftMapHistoryDays,
            onHistoryDaysChange = { draftMapHistoryDays = it },
        )

        LocationCard(
            smoothPosition = state.smoothPosition,
            onSmoothPositionChange = { onAction(SettingsAction.SetSmoothPosition(it)) },
        )

        BluetoothCard(
            bridgeRunning = bridgeRunning,
            bluetoothEnrollmentRunning = enrollment.busy,
            bluetoothEnrollmentMessage = enrollment.message,
            bluetoothEnrollmentError = enrollment is EnrollmentState.Failed,
            onEnrollBluetooth = { onAction(SettingsAction.EnrollBluetooth) },
        )

        ReconnectCard(
            retryIntervalSeconds = draftRetryIntervalSeconds,
            onRetryIntervalSecondsChange = { draftRetryIntervalSeconds = it },
            giveUpSeconds = draftGiveUpSeconds,
            onGiveUpSecondsChange = { draftGiveUpSeconds = it },
        )

        ReceiverOnPluginCard(
            autoConnectEnabled = state.autoConnectOnPlugin,
            onAutoConnectEnabledChange = { onAction(SettingsAction.SetAutoConnect(it)) },
            autoRecordEnabled = state.autoRecordOnPlugin,
            onAutoRecordEnabledChange = { onAction(SettingsAction.SetAutoRecord(it)) },
            autoRecordFolderLabel = state.autoRecordFolderLabel,
            onChooseAutoRecordFolder = { onAction(SettingsAction.ChooseAutoRecordFolder) },
        )

        TxApprovalCard(
            txApproved = state.txApproved,
            onRevokeTxApproval = { onAction(SettingsAction.RevokeTxApproval) },
        )

        NotificationsCard(
            stationDiscoveryNotificationEnabled = state.notifyStationDiscovery,
            onStationDiscoveryNotificationChange = { onAction(SettingsAction.SetStationDiscoveryNotification(it)) },
            appUpdateNotificationEnabled = state.notifyAppUpdate,
            onAppUpdateNotificationChange = { onAction(SettingsAction.SetAppUpdateNotification(it)) },
        )

        AppearanceCard(
            themeMode = state.themeMode,
            onThemeModeChange = { onAction(SettingsAction.SetThemeMode(it)) },
            displayAlwaysOnEnabled = state.displayAlwaysOn,
            onDisplayAlwaysOnEnabledChange = { onAction(SettingsAction.SetDisplayAlwaysOn(it)) },
        )

        BatteryCard(
            optimizationIgnored = state.batteryOptimizationIgnored,
            onOpenSettings = { onAction(SettingsAction.OpenBatterySettings) },
        )

        DebugCard(
            debugMenuEnabled = state.debugMenuEnabled,
            onDebugMenuEnabledChange = { onAction(SettingsAction.SetDebugMenuEnabled(it)) },
        )

        Button(
            onClick = {
                val dimensions = VehicleDimensions.fromFields(draftSremProfile, draftLength, draftWidth, draftTrailer)
                onAction(
                    SettingsAction.Save(SettingsEdit(
                        mqtt = MqttSettingsEdit(
                            brokerUri = draftMqttUri,
                            nodeId = draftNodeId,
                            queueLength = draftMaxQueueLength,
                            queueAgeSeconds = draftMaxQueueAgeSeconds,
                        ),
                        vehicleProfile = draftSremProfile,
                        vehicleDimensions = dimensions,
                        mapStationTimeoutSeconds = draftMapStationTimeoutSeconds,
                        mapHistoryDays = draftMapHistoryDays,
                        reconnect = ReconnectSettingsEdit(
                            retryIntervalSeconds = draftRetryIntervalSeconds,
                            giveUpSeconds = draftGiveUpSeconds,
                        ),
                    )),
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(
                "Save",
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
internal fun SettingToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    tag: String? = null,
) {
    // Fade the whole row, not just the switch.
    val contentAlpha = if (enabled) 1f else DisabledContentAlpha

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.size(12.dp))
        }
        Column(
            modifier = Modifier.weight(1f),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
            )
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = citsSwitchColors(),
            modifier = tag?.let { Modifier.testTag(it) } ?: Modifier,
        )
    }
}

@Composable
internal fun StatusMessageRow(
    message: String,
    isError: Boolean,
    icon: ImageVector,
) {

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isError) {
                MaterialTheme.colorScheme.error
            } else {
                CitsTheme.colors.info
            },
            modifier = Modifier.size(18.dp),
        )
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = if (isError) {
                MaterialTheme.colorScheme.error
            } else {
                CitsTheme.colors.info
            },
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/** A settings card: icon, title and subtitle, an optional trailing control, then the section's content. */
@Composable
internal fun SettingsSection(
    title: String,
    subtitle: String,
    leading: @Composable () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {},
    divider: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CitsTheme.colors.card),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                leading()
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                ) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                trailing()
            }
            if (divider) {
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
            content()
        }
    }
}

@Composable
internal fun SectionIcon(icon: ImageVector, tint: Color, container: Color) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(container),
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
    }
}
