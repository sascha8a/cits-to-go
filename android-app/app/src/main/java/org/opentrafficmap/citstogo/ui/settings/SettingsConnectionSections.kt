package org.opentrafficmap.citstogo.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.opentrafficmap.citstogo.ui.theme.CitsTheme
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.ui.components.citsSwitchColors

@Composable
internal fun ReconnectCard(
    retryIntervalSeconds: String,
    onRetryIntervalSecondsChange: (String) -> Unit,
    giveUpSeconds: String,
    onGiveUpSecondsChange: (String) -> Unit,
) {
    SettingsSection(
        leading = { SectionIcon(Icons.Rounded.Schedule, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer) },
        title = stringResource(R.string.reconnect_title),
        subtitle = stringResource(R.string.reconnect_description),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = retryIntervalSeconds,
                onValueChange = onRetryIntervalSecondsChange,
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                label = { Text(stringResource(R.string.reconnect_retry_interval)) },
                placeholder = { Text("1") },
            )

            OutlinedTextField(
                value = giveUpSeconds,
                onValueChange = onGiveUpSecondsChange,
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                label = { Text(stringResource(R.string.reconnect_give_up)) },
                placeholder = { Text("30") },
            )
        }
    }
}

@Composable
internal fun MqttCard(
    mqttUri: String,
    onMqttUriChange: (String) -> Unit,
    mqttEnabled: Boolean,
    onMqttEnabledChange: (Boolean) -> Unit,
    nodeId: String,
    onNodeIdChange: (String) -> Unit,
    maxQueueLength: String,
    onMaxQueueLengthChange: (String) -> Unit,
    maxQueueAgeSeconds: String,
    onMaxQueueAgeSecondsChange: (String) -> Unit,
) {
    SettingsSection(
        leading = {
            SectionIcon(
                Icons.Rounded.Cloud,
                tint = if (mqttEnabled) MaterialTheme.colorScheme.primary else CitsTheme.colors.disabled,
                container = MaterialTheme.colorScheme.primaryContainer,
            )
        },
        title = "MQTT",
        subtitle = if (mqttEnabled) {
            "Connect to the broker and identify this node"
        } else {
            "Disabled. Capture, PCAP, and CAM keep working without a broker"
        },
        trailing = {
            Switch(
                checked = mqttEnabled,
                onCheckedChange = onMqttEnabledChange,
                colors = citsSwitchColors(),
            )
        },
    ) {
        OutlinedTextField(
            value = mqttUri,
            onValueChange = onMqttUriChange,
            enabled = mqttEnabled,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Broker URL") },
            placeholder = { Text("mqtt://broker.example:1883") },
            trailingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Link,
                    contentDescription = "Broker link",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            },
        )

        OutlinedTextField(
            value = nodeId,
            onValueChange = onNodeIdChange,
            enabled = mqttEnabled,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Node ID") },
            trailingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Computer,
                    contentDescription = "Node ID computer",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            },
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = maxQueueLength,
                onValueChange = onMaxQueueLengthChange,
                enabled = mqttEnabled,
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("Max queue length") },
                placeholder = { Text("100") },
                trailingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Storage,
                        contentDescription = "Queue length storage",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                },
            )

            OutlinedTextField(
                value = maxQueueAgeSeconds,
                onValueChange = onMaxQueueAgeSecondsChange,
                enabled = mqttEnabled,
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("Max queue age") },
                placeholder = { Text("0.2") },
                suffix = { Text("s") },
                trailingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = "Queue age schedule",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                },
            )
        }
    }
}

@Composable
internal fun BluetoothCard(
    bridgeRunning: Boolean,
    bluetoothEnrollmentRunning: Boolean,
    bluetoothEnrollmentMessage: String,
    bluetoothEnrollmentError: Boolean,
    onEnrollBluetooth: () -> Unit,
) {
    SettingsSection(
        leading = { SectionIcon(Icons.Rounded.Bluetooth, MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.secondaryContainer) },
        title = "Bluetooth",
        subtitle = "Enrollment uses USB once. Afterwards the Bluetooth bond secures normal connections.",
    ) {
        Button(
            onClick = onEnrollBluetooth,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            enabled = !bridgeRunning && !bluetoothEnrollmentRunning,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.primary,
            ),
        ) {
            Text(
                if (bluetoothEnrollmentRunning) "Enrolling…" else "Enroll this phone for Bluetooth",
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        if (bridgeRunning) {
            StatusMessageRow(
                message = "Stop the active connection before enrollment.",
                isError = false,
                icon = Icons.Rounded.Info,
            )
        } else if (bluetoothEnrollmentMessage.isNotBlank()) {
            StatusMessageRow(
                message = bluetoothEnrollmentMessage,
                isError = bluetoothEnrollmentError,
                icon = Icons.Rounded.Info,
            )
        }
    }
}

@Composable
internal fun ReceiverOnPluginCard(
    autoConnectEnabled: Boolean,
    onAutoConnectEnabledChange: (Boolean) -> Unit,
    autoRecordEnabled: Boolean,
    onAutoRecordEnabledChange: (Boolean) -> Unit,
    autoRecordFolderLabel: String,
    onChooseAutoRecordFolder: () -> Unit,
) {
    SettingsSection(
        leading = { SectionIcon(Icons.Rounded.Usb, MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.secondaryContainer) },
        title = stringResource(R.string.plugin_title),
        subtitle = stringResource(R.string.plugin_description),
    ) {
        SettingToggleRow(
            icon = Icons.Rounded.Link,
            title = stringResource(R.string.plugin_auto_connect),
            description = stringResource(R.string.plugin_auto_connect_description),
            checked = autoConnectEnabled,
            onCheckedChange = onAutoConnectEnabledChange,
            tag = "auto_connect_switch",
        )

        // Auto-record requires auto-connect.
        SettingToggleRow(
            icon = Icons.Rounded.Storage,
            title = stringResource(R.string.plugin_auto_record),
            description = stringResource(R.string.plugin_auto_record_description),
            checked = autoRecordEnabled,
            onCheckedChange = onAutoRecordEnabledChange,
            enabled = autoConnectEnabled,
            tag = "auto_record_switch",
        )

        if (autoRecordEnabled && !autoConnectEnabled) {
            StatusMessageRow(
                message = stringResource(R.string.plugin_auto_record_needs_connect),
                isError = false,
                icon = Icons.Rounded.Info,
            )
        }

        if (autoRecordEnabled) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.FolderOpen,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                ) {
                    Text(
                        stringResource(R.string.plugin_folder_title),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        autoRecordFolderLabel.ifBlank {
                            stringResource(R.string.plugin_folder_not_chosen)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(
                    onClick = onChooseAutoRecordFolder,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.primary,
                    ),
                ) {
                    Text(
                        stringResource(R.string.plugin_folder_button),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            if (autoRecordFolderLabel.isBlank()) {
                StatusMessageRow(
                    message = stringResource(R.string.plugin_folder_missing),
                    isError = true,
                    icon = Icons.Rounded.Info,
                )
            }
        }
    }
}

@Composable
internal fun TxApprovalCard(
    txApproved: Boolean,
    onRevokeTxApproval: () -> Unit,
) {
    SettingsSection(
        leading = { SectionIcon(Icons.Rounded.CellTower, MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.secondaryContainer) },
        title = "TX Transmission",
        subtitle = "Regulated radio transmission in the 5.9 GHz ITS band",
    ) {
        StatusMessageRow(
            message = if (txApproved) {
                "TX approval is active. The device may transmit around you."
            } else {
                "TX approval is not active. Capture, PCAP, and MQTT keep working."
            },
            isError = false,
            icon = Icons.Rounded.Info,
        )

        Text(
            "To unlock TX: shake this phone firmly anywhere in the app. On the TX approval " +
                "screen, confirm the regulation notice and pull the red handle fully to the " +
                "right. TX stays approved until you revoke it here.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Button(
            onClick = onRevokeTxApproval,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            enabled = txApproved,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (txApproved) {
                    CitsTheme.colors.errorLight
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                contentColor = if (txApproved) {
                    MaterialTheme.colorScheme.error
                } else {
                    CitsTheme.colors.disabled
                },
            ),
        ) {
            Text(
                if (txApproved) "Revoke TX Approval" else "TX Approval not active",
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}
