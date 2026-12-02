package org.opentrafficmap.citstogo

import org.opentrafficmap.citstogo.data.MqttSettingsEdit
import org.opentrafficmap.citstogo.data.SettingsEdit
import org.opentrafficmap.citstogo.ui.EnrollmentState
import org.opentrafficmap.citstogo.ui.SettingsAction
import org.opentrafficmap.citstogo.ui.SettingsUiState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import org.opentrafficmap.citstogo.cam.VehicleDimensions
import org.opentrafficmap.citstogo.livemap.LiveMapModel
import org.opentrafficmap.citstogo.livemap.MapHistoryDays
import org.opentrafficmap.citstogo.livemap.MapStationTimeout
import org.opentrafficmap.citstogo.srem.SremProfile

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
    // The size fields show the stored size of the profile the carousel shows; another profile starts from its own.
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
    // All days show as the empty field with its placeholder.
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
        )

        MapCard(
            stationTimeoutSeconds = draftMapStationTimeoutSeconds,
            onStationTimeoutSecondsChange = { draftMapStationTimeoutSeconds = it },
            historyDays = draftMapHistoryDays,
            onHistoryDaysChange = { draftMapHistoryDays = it },
        )

        BluetoothCard(
            bridgeRunning = bridgeRunning,
            bluetoothEnrollmentRunning = enrollment.busy,
            bluetoothEnrollmentMessage = enrollment.message,
            bluetoothEnrollmentError = enrollment is EnrollmentState.Failed,
            onEnrollBluetooth = { onAction(SettingsAction.EnrollBluetooth) },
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
                val dimensions = when {
                    VehicleDimensions.applies(draftSremProfile) -> VehicleDimensions(
                        lengthDm = VehicleDimensions.parseMeters(draftLength, VehicleDimensions.MAX_LENGTH_DM),
                        widthDm = VehicleDimensions.parseMeters(draftWidth, VehicleDimensions.MAX_WIDTH_DM),
                        trailer = draftTrailer,
                    )
                    // A cyclist has the trailer setting without a length or width.
                    VehicleDimensions.hasTrailerSetting(draftSremProfile) ->
                        VehicleDimensions.UNAVAILABLE.copy(trailer = draftTrailer)
                    else -> null
                }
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
private fun MqttCard(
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
    val context = LocalContext.current

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color(ContextCompat.getColor(context, R.color.card)),
        ),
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
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(ContextCompat.getColor(context, R.color.primary_container))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Cloud,
                        contentDescription = null,
                        tint = if (mqttEnabled) {
                            Color(ContextCompat.getColor(context, R.color.primary))
                        } else {
                            Color(ContextCompat.getColor(context, R.color.disabled))
                        },
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                ) {
                    Text(
                        "MQTT",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface)),
                    )
                    Text(
                        if (mqttEnabled) {
                            "Connect to the broker and identify this node"
                        } else {
                            "Disabled. Capture, PCAP, and CAM keep working without a broker"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
                    )
                }
                Switch(
                    checked = mqttEnabled,
                    onCheckedChange = onMqttEnabledChange,
                    colors = citsSwitchColors(context),
                )
            }

            HorizontalDivider(
                color = Color(ContextCompat.getColor(context, R.color.divider)),
                modifier = Modifier.padding(vertical = 4.dp),
            )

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
                        tint = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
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
                        tint = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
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
                            tint = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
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
                            tint = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
                            modifier = Modifier.size(20.dp),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun VehicleTypeCard(
    sremProfile: SremProfile,
    onSremProfileChange: (SremProfile) -> Unit,
    length: String,
    onLengthChange: (String) -> Unit,
    width: String,
    onWidthChange: (String) -> Unit,
    trailer: VehicleDimensions.Trailer,
    onTrailerChange: (VehicleDimensions.Trailer) -> Unit,
) {
    val context = LocalContext.current

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color(ContextCompat.getColor(context, R.color.card)),
        ),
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
                // Follows the trailer choice at once, before Save.
                VehicleProfileIcon(sremProfile, trailer = trailer != VehicleDimensions.Trailer.NONE, size = 40.dp)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                ) {
                    Text(
                        "Vehicle Type",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface)),
                    )
                    Text(
                        "Used for CAM broadcasts and SREM requests",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
                    )
                }
            }

            HorizontalDivider(
                color = Color(ContextCompat.getColor(context, R.color.divider)),
                modifier = Modifier.padding(vertical = 4.dp),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        val index = SremProfile.entries.indexOf(sremProfile)
                        val newIndex = (index - 1 + SremProfile.entries.size) % SremProfile.entries.size
                        onSremProfileChange(SremProfile.entries[newIndex])
                    },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = "Previous",
                        tint = Color(ContextCompat.getColor(context, R.color.primary)),
                        modifier = Modifier.size(28.dp),
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                        .height(48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(ContextCompat.getColor(context, R.color.primary_container))),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        sremProfile.displayName,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(ContextCompat.getColor(context, R.color.primary)),
                        fontSize = 15.sp,
                    )
                }

                IconButton(
                    onClick = {
                        val index = SremProfile.entries.indexOf(sremProfile)
                        val newIndex = (index + 1) % SremProfile.entries.size
                        onSremProfileChange(SremProfile.entries[newIndex])
                    },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "Next",
                        tint = Color(ContextCompat.getColor(context, R.color.primary)),
                        modifier = Modifier.size(28.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                SremProfile.entries.forEach { profile ->
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .size(if (profile == sremProfile) 8.dp else 6.dp)
                            .clip(CircleShape)
                            .background(
                                if (profile == sremProfile) {
                                    Color(ContextCompat.getColor(context, R.color.primary))
                                } else {
                                    Color(ContextCompat.getColor(context, R.color.border))
                                },
                            ),
                    )
                }
            }

            when {
                VehicleDimensions.applies(sremProfile) -> VehicleDimensionsFields(
                    length = length,
                    onLengthChange = onLengthChange,
                    width = width,
                    onWidthChange = onWidthChange,
                    trailer = trailer.takeIf { VehicleDimensions.hasTrailerSetting(sremProfile) },
                    onTrailerChange = onTrailerChange,
                )
                // A trailer included in the length needs a length, which a cyclist does not send.
                VehicleDimensions.hasTrailerSetting(sremProfile) -> Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        stringResource(R.string.vehicle_dimensions_trailer_only),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
                    )
                    VehicleTrailerOptions(
                        trailer = trailer,
                        onTrailerChange = onTrailerChange,
                        options = listOf(VehicleDimensions.Trailer.NONE, VehicleDimensions.Trailer.UNKNOWN_LENGTH),
                    )
                }
                else -> Text(
                    stringResource(R.string.vehicle_dimensions_not_applicable),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
                )
            }
        }
    }
}

/**
 * Length, width and trailer of a vehicle profile, as its CAMs carry them. A profile without a trailer setting passes a
 * `null` [trailer].
 */
@Composable
private fun VehicleDimensionsFields(
    length: String,
    onLengthChange: (String) -> Unit,
    width: String,
    onWidthChange: (String) -> Unit,
    trailer: VehicleDimensions.Trailer?,
    onTrailerChange: (VehicleDimensions.Trailer) -> Unit,
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = length,
                onValueChange = onLengthChange,
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text(stringResource(R.string.vehicle_length_label)) },
                suffix = { Text(stringResource(R.string.vehicle_size_suffix)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            OutlinedTextField(
                value = width,
                onValueChange = onWidthChange,
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text(stringResource(R.string.vehicle_width_label)) },
                suffix = { Text(stringResource(R.string.vehicle_size_suffix)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
        }
        Text(
            stringResource(R.string.vehicle_dimensions_supporting),
            style = MaterialTheme.typography.bodySmall,
            color = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
        )
        if (trailer != null) VehicleTrailerOptions(trailer = trailer, onTrailerChange = onTrailerChange)
    }
}

/** The trailer settings of a vehicle profile as radio buttons, those in [options]. */
@Composable
private fun VehicleTrailerOptions(
    trailer: VehicleDimensions.Trailer,
    onTrailerChange: (VehicleDimensions.Trailer) -> Unit,
    options: List<VehicleDimensions.Trailer> = VehicleDimensions.Trailer.entries,
) {
    val context = LocalContext.current
    options.forEach { option ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectable(
                    selected = trailer == option,
                    role = Role.RadioButton,
                    onClick = { onTrailerChange(option) },
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = trailer == option, onClick = null)
            Text(
                stringResource(
                    when (option) {
                        VehicleDimensions.Trailer.NONE -> R.string.vehicle_trailer_none
                        VehicleDimensions.Trailer.KNOWN_LENGTH -> R.string.vehicle_trailer_known_length
                        VehicleDimensions.Trailer.UNKNOWN_LENGTH -> R.string.vehicle_trailer_unknown_length
                    },
                ),
                modifier = Modifier.padding(start = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = Color(ContextCompat.getColor(context, R.color.on_surface)),
            )
        }
    }
}
@Composable
private fun MapCard(
    stationTimeoutSeconds: String,
    onStationTimeoutSecondsChange: (String) -> Unit,
    historyDays: String,
    onHistoryDaysChange: (String) -> Unit,
) {
    val context = LocalContext.current
    val range = MapStationTimeout.RANGE_SECONDS

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color(ContextCompat.getColor(context, R.color.card)),
        ),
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
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(ContextCompat.getColor(context, R.color.primary_container))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Map,
                        contentDescription = null,
                        tint = Color(ContextCompat.getColor(context, R.color.primary)),
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                ) {
                    Text(
                        "Map",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface)),
                    )
                    Text(
                        "Received stations and DENM events",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
                    )
                }
            }

            HorizontalDivider(
                color = Color(ContextCompat.getColor(context, R.color.divider)),
                modifier = Modifier.padding(vertical = 4.dp),
            )

            OutlinedTextField(
                value = stationTimeoutSeconds,
                onValueChange = onStationTimeoutSecondsChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Station timeout") },
                placeholder = { Text(MapStationTimeout.DEFAULT_SECONDS.toString()) },
                suffix = { Text("s") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = {
                    Text(
                        "Markers turn grey after ${LiveMapModel.STALE_AFTER_MS / 1_000} s without a CAM and " +
                            "disappear after this timeout (${range.first}–${range.last} s). Road side units stay " +
                            "at least ${LiveMapModel.MIN_ROAD_SIDE_UNIT_TIMEOUT_MS / 1_000} s.",
                    )
                },
                trailingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
                        modifier = Modifier.size(20.dp),
                    )
                },
            )

            OutlinedTextField(
                value = historyDays,
                onValueChange = onHistoryDaysChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.map_history_days_label)) },
                placeholder = { Text(stringResource(R.string.map_history_days_placeholder)) },
                suffix = { Text(stringResource(R.string.map_history_days_suffix)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = { Text(stringResource(R.string.map_history_days_supporting)) },
                trailingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
                        modifier = Modifier.size(20.dp),
                    )
                },
            )
        }
    }
}

@Composable
private fun BluetoothCard(
    bridgeRunning: Boolean,
    bluetoothEnrollmentRunning: Boolean,
    bluetoothEnrollmentMessage: String,
    bluetoothEnrollmentError: Boolean,
    onEnrollBluetooth: () -> Unit,
) {
    val context = LocalContext.current

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color(ContextCompat.getColor(context, R.color.card)),
        ),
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
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(ContextCompat.getColor(context, R.color.secondary_container))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bluetooth,
                        contentDescription = null,
                        tint = Color(ContextCompat.getColor(context, R.color.secondary)),
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                ) {
                    Text(
                        "Bluetooth",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface)),
                    )
                    Text(
                        "Enrollment uses USB once. Afterwards the Bluetooth bond secures normal connections.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
                    )
                }
            }

            HorizontalDivider(
                color = Color(ContextCompat.getColor(context, R.color.divider)),
                modifier = Modifier.padding(vertical = 4.dp),
            )

            Button(
                onClick = onEnrollBluetooth,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                enabled = !bridgeRunning && !bluetoothEnrollmentRunning,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(ContextCompat.getColor(context, R.color.primary_container)),
                    contentColor = Color(ContextCompat.getColor(context, R.color.primary)),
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
}

@Composable
private fun ReceiverOnPluginCard(
    autoConnectEnabled: Boolean,
    onAutoConnectEnabledChange: (Boolean) -> Unit,
    autoRecordEnabled: Boolean,
    onAutoRecordEnabledChange: (Boolean) -> Unit,
    autoRecordFolderLabel: String,
    onChooseAutoRecordFolder: () -> Unit,
) {
    val context = LocalContext.current

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color(ContextCompat.getColor(context, R.color.card)),
        ),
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
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(ContextCompat.getColor(context, R.color.secondary_container))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Usb,
                        contentDescription = null,
                        tint = Color(ContextCompat.getColor(context, R.color.secondary)),
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                ) {
                    Text(
                        stringResource(R.string.plugin_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface)),
                    )
                    Text(
                        stringResource(R.string.plugin_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
                    )
                }
            }

            HorizontalDivider(
                color = Color(ContextCompat.getColor(context, R.color.divider)),
                modifier = Modifier.padding(vertical = 4.dp),
            )

            SettingToggleRow(
                icon = Icons.Rounded.Link,
                title = stringResource(R.string.plugin_auto_connect),
                description = stringResource(R.string.plugin_auto_connect_description),
                checked = autoConnectEnabled,
                onCheckedChange = onAutoConnectEnabledChange,
                tag = "auto_connect_switch",
            )

            // Recording rides on the connection, so without it the switch would only promise an empty file.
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
                        tint = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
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
                            color = Color(ContextCompat.getColor(context, R.color.on_surface)),
                        )
                        Text(
                            autoRecordFolderLabel.ifBlank {
                                stringResource(R.string.plugin_folder_not_chosen)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
                        )
                    }
                    Button(
                        onClick = onChooseAutoRecordFolder,
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(ContextCompat.getColor(context, R.color.primary_container)),
                            contentColor = Color(ContextCompat.getColor(context, R.color.primary)),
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
}

@Composable
private fun AppearanceCard(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    displayAlwaysOnEnabled: Boolean,
    onDisplayAlwaysOnEnabledChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color(ContextCompat.getColor(context, R.color.card)),
        ),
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
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(ContextCompat.getColor(context, R.color.primary_container))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Palette,
                        contentDescription = null,
                        tint = Color(ContextCompat.getColor(context, R.color.primary)),
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                ) {
                    Text(
                        "Appearance",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface)),
                    )
                    Text(
                        "Choose the colour theme and display behaviour.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
                    )
                }
            }

            HorizontalDivider(
                color = Color(ContextCompat.getColor(context, R.color.divider)),
                modifier = Modifier.padding(vertical = 4.dp),
            )

            ThemeMode.entries.forEach { mode ->
                ThemeOptionRow(
                    icon = when (mode) {
                        ThemeMode.Light -> Icons.Rounded.LightMode
                        ThemeMode.Dark -> Icons.Rounded.DarkMode
                        ThemeMode.System -> Icons.Rounded.BrightnessAuto
                    },
                    label = mode.label,
                    selected = mode == themeMode,
                    onSelect = { onThemeModeChange(mode) },
                )
            }

            HorizontalDivider(
                color = Color(ContextCompat.getColor(context, R.color.divider)),
                modifier = Modifier.padding(vertical = 4.dp),
            )

            SettingToggleRow(
                icon = Icons.Rounded.BrightnessHigh,
                title = "Display Always On",
                description = "Keep the phone awake and the screen on while the app is in the foreground.",
                checked = displayAlwaysOnEnabled,
                onCheckedChange = onDisplayAlwaysOnEnabledChange,
            )
        }
    }
}

@Composable
private fun ThemeOptionRow(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val context = LocalContext.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onSelect)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
            modifier = Modifier.size(20.dp),
        )
        Text(
            label,
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = Color(ContextCompat.getColor(context, R.color.on_surface)),
        )
        RadioButton(
            selected = selected,
            onClick = onSelect,
        )
    }
}

@Composable
private fun NotificationsCard(
    stationDiscoveryNotificationEnabled: Boolean,
    onStationDiscoveryNotificationChange: (Boolean) -> Unit,
    appUpdateNotificationEnabled: Boolean,
    onAppUpdateNotificationChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color(ContextCompat.getColor(context, R.color.card)),
        ),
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
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(ContextCompat.getColor(context, R.color.primary_container))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Notifications,
                        contentDescription = null,
                        tint = Color(ContextCompat.getColor(context, R.color.primary)),
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                ) {
                    Text(
                        "Notifications",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface)),
                    )
                    Text(
                        "Choose when the app alerts you outside the foreground.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
                    )
                }
            }

            HorizontalDivider(
                color = Color(ContextCompat.getColor(context, R.color.divider)),
                modifier = Modifier.padding(vertical = 4.dp),
            )

            SettingToggleRow(
                title = "Station discovery",
                description = "Notify when a new C-ITS station is discovered.",
                checked = stationDiscoveryNotificationEnabled,
                onCheckedChange = onStationDiscoveryNotificationChange,
            )

            SettingToggleRow(
                title = "App updates",
                description = "Notify when a new release is available on Codeberg.",
                checked = appUpdateNotificationEnabled,
                onCheckedChange = onAppUpdateNotificationChange,
            )
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    tag: String? = null,
) {
    val context = LocalContext.current
    // A dead row fades as a whole, the way Material fades a control: the switch alone fading left the
    // words at full strength next to it, so only the difference between two greys said it was off limits.
    val contentAlpha = if (enabled) 1f else DisabledContentAlpha

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color(ContextCompat.getColor(context, R.color.on_surface_variant)).copy(alpha = contentAlpha),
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
                color = Color(ContextCompat.getColor(context, R.color.on_surface)).copy(alpha = contentAlpha),
            )
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = Color(ContextCompat.getColor(context, R.color.on_surface_variant)).copy(alpha = contentAlpha),
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = citsSwitchColors(context),
            modifier = tag?.let { Modifier.testTag(it) } ?: Modifier,
        )
    }
}

@Composable
private fun TxApprovalCard(
    txApproved: Boolean,
    onRevokeTxApproval: () -> Unit,
) {
    val context = LocalContext.current

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color(ContextCompat.getColor(context, R.color.card)),
        ),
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
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(ContextCompat.getColor(context, R.color.secondary_container))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CellTower,
                        contentDescription = null,
                        tint = Color(ContextCompat.getColor(context, R.color.secondary)),
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                ) {
                    Text(
                        "TX Transmission",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface)),
                    )
                    Text(
                        "Regulated radio transmission in the 5.9 GHz ITS band",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
                    )
                }
            }

            HorizontalDivider(
                color = Color(ContextCompat.getColor(context, R.color.divider)),
                modifier = Modifier.padding(vertical = 4.dp),
            )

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
                color = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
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
                        Color(ContextCompat.getColor(context, R.color.error_light))
                    } else {
                        Color(ContextCompat.getColor(context, R.color.divider))
                    },
                    contentColor = if (txApproved) {
                        Color(ContextCompat.getColor(context, R.color.error))
                    } else {
                        Color(ContextCompat.getColor(context, R.color.disabled))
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
}

/**
 * Says whether Android is allowed to optimise this app away, and opens the system list that decides it.
 *
 * The capture's partial wake lock is what keeps the receiver polled while the screen is off, and an
 * application wake lock is ignored while its uid is being optimised, so a restricted app loses the
 * link without losing the notification. Only the settings list is opened from here: the one-tap
 * request is reserved for use cases Play does not consider this one to be.
 */
@Composable
private fun BatteryCard(
    optimizationIgnored: Boolean,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color(ContextCompat.getColor(context, R.color.card)),
        ),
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
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(ContextCompat.getColor(context, R.color.tertiary_container))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BatteryChargingFull,
                        contentDescription = null,
                        tint = Color(ContextCompat.getColor(context, R.color.tertiary)),
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                ) {
                    Text(
                        "Background running",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface)),
                    )
                    Text(
                        "A capture keeps the receiver polled with a wake lock, and battery optimisation ignores it. " +
                            "Allow unrestricted battery use to keep capturing with the screen off.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
                    )
                }
            }

            StatusMessageRow(
                message = if (optimizationIgnored) {
                    "Battery optimisation: unrestricted."
                } else {
                    "Battery optimisation is restricted for this app."
                },
                isError = !optimizationIgnored,
                icon = Icons.Rounded.BatteryChargingFull,
            )

            Button(
                onClick = onOpenSettings,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(ContextCompat.getColor(context, R.color.primary_container)),
                    contentColor = Color(ContextCompat.getColor(context, R.color.primary)),
                ),
            ) {
                Text(
                    "Open battery settings",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun DebugCard(
    debugMenuEnabled: Boolean,
    onDebugMenuEnabledChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color(ContextCompat.getColor(context, R.color.card)),
        ),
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
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(ContextCompat.getColor(context, R.color.tertiary_container))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Build,
                        contentDescription = null,
                        tint = Color(ContextCompat.getColor(context, R.color.tertiary)),
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                ) {
                    Text(
                        stringResource(R.string.debug_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface)),
                    )
                    Text(
                        stringResource(R.string.debug_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
                    )
                }
                Switch(
                    checked = debugMenuEnabled,
                    onCheckedChange = onDebugMenuEnabledChange,
                    colors = citsSwitchColors(context),
                )
            }
        }
    }
}

@Composable
private fun StatusMessageRow(
    message: String,
    isError: Boolean,
    icon: ImageVector,
) {
    val context = LocalContext.current

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isError) {
                Color(ContextCompat.getColor(context, R.color.error))
            } else {
                Color(ContextCompat.getColor(context, R.color.info))
            },
            modifier = Modifier.size(18.dp),
        )
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = if (isError) {
                Color(ContextCompat.getColor(context, R.color.error))
            } else {
                Color(ContextCompat.getColor(context, R.color.info))
            },
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}
