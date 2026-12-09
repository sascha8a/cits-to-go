package org.opentrafficmap.citstogo.ui.flashing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.flashing.FirmwareBoard
import org.opentrafficmap.citstogo.flashing.FirmwareFlashLog
import org.opentrafficmap.citstogo.flashing.FirmwareImage
import org.opentrafficmap.citstogo.flashing.FlashDevice
import org.opentrafficmap.citstogo.flashing.FirmwareFlashLogEntry
import org.opentrafficmap.citstogo.flashing.FirmwareRelease
import org.opentrafficmap.citstogo.ui.theme.CitsTheme
import org.opentrafficmap.citstogo.ui.FirmwareFlashingPhase
import org.opentrafficmap.citstogo.ui.FirmwareFlashingState
import org.opentrafficmap.citstogo.ui.TxApprovalSlider
import org.opentrafficmap.citstogo.ui.components.ActivityRow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlashingPage(
    state: FirmwareFlashingState,
    log: List<FirmwareFlashLogEntry>,
    bridgeRunning: Boolean,
    onRetryRelease: () -> Unit,
    onSelectRelease: (FirmwareRelease) -> Unit,
    onSelectBoard: (String) -> Unit = {},
    onSelectFirmware: (String) -> Unit = {},
    onSelectDevice: (String) -> Unit = {},
    onChooseCustomFirmware: () -> Unit,
    onUseReleaseFirmware: () -> Unit,
    onFlash: () -> Unit,
) {
    val lookupRunning = state.phase == FirmwareFlashingPhase.LoadingRelease
    Column(
        Modifier
            .fillMaxWidth()
            .background(CitsTheme.colors.card, RoundedCornerShape(8.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("ESP32-C5 firmware", style = MaterialTheme.typography.titleMedium)
        if (!state.customFirmware) {
            FirmwareReleaseDropdown(
                releases = state.availableReleases,
                selectedTag = state.releaseTag,
                loading = lookupRunning,
                enabled = !state.busy,
                onSelect = onSelectRelease,
                onRefresh = onRetryRelease,
            )
        }
        if (!state.customFirmware && state.boards.isNotEmpty()) {
            ChoiceDropdown(
                title = stringResource(R.string.flash_board_label),
                items = state.boards,
                selected = state.selectedBoard,
                itemText = FirmwareBoard::name,
                placeholder = stringResource(R.string.flash_board_placeholder),
                enabled = !state.busy,
                onSelect = { onSelectBoard(it.id) },
                modifier = Modifier.testTag("flash_board_dropdown"),
            )
            state.selectedBoard?.let { board ->
                if (board.note.isNotBlank()) {
                    Text(board.note, style = MaterialTheme.typography.bodySmall)
                }
                if (board.experimental) {
                    Text(
                        stringResource(R.string.flash_board_untested),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (state.boardImages.size > 1) {
                ChoiceDropdown(
                    title = stringResource(R.string.flash_firmware_label),
                    items = state.boardImages,
                    selected = state.selectedImage,
                    itemText = FirmwareImage::firmwareName,
                    placeholder = stringResource(R.string.flash_firmware_label),
                    enabled = !state.busy,
                    onSelect = { onSelectFirmware(it.firmwareId) },
                    supporting = state.selectedImage?.description?.takeIf { it.isNotBlank() },
                )
            }
        }
        if (state.devices.size > 1) {
            ChoiceDropdown(
                title = stringResource(R.string.flash_device_label),
                items = state.devices,
                selected = state.devices.firstOrNull { it.id == state.selectedDeviceId },
                itemText = FlashDevice::label,
                placeholder = stringResource(R.string.flash_device_placeholder),
                enabled = !state.busy,
                onSelect = { onSelectDevice(it.id) },
                modifier = Modifier.testTag("flash_device_dropdown"),
            )
        }
        FlashingDetail("App version", state.appVersion)
        FlashingDetail(
            "Source",
            when {
                state.customFirmware -> "Custom file"
                state.releaseTag != null -> state.releaseTag
                lookupRunning -> "Loading…"
                state.phase == FirmwareFlashingPhase.Error -> "Not found"
                else -> "Not set"
            },
        )
        FlashingDetail(
            "Firmware",
            when {
                state.firmwareName != null -> state.firmwareName
                lookupRunning -> "Loading…"
                state.phase == FirmwareFlashingPhase.Error -> "Unavailable"
                else -> "Not set"
            },
        )
        FlashingDetail("Device", state.deviceName ?: "Waiting for ESP32-C5…")
        Text(
            if (bridgeRunning && !state.busy && state.phase != FirmwareFlashingPhase.Error && state.phase != FirmwareFlashingPhase.Complete) {
                "The receiver is running. It will be stopped automatically before flashing starts."
            } else {
                state.message
            },
            style = MaterialTheme.typography.bodyMedium,
            color = when (state.phase) {
                FirmwareFlashingPhase.Error -> MaterialTheme.colorScheme.error
                FirmwareFlashingPhase.Complete -> CitsTheme.colors.successVariant
                else -> MaterialTheme.colorScheme.secondary
            },
        )
        if (state.busy || state.phase == FirmwareFlashingPhase.Complete) {
            LinearProgressIndicator(
                progress = { state.progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            Text("${(state.progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
        }
        if (state.phase == FirmwareFlashingPhase.Error && state.releaseTag == null && !state.customFirmware) {
            Button(onClick = onRetryRelease, modifier = Modifier.fillMaxWidth()) {
                Text("Reload release list")
            }
        }
        OutlinedButton(
            onClick = onChooseCustomFirmware,
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (state.customFirmware) "Choose another firmware.bin" else "Choose custom firmware.bin")
        }
        if (state.customFirmware) {
            TextButton(
                onClick = onUseReleaseFirmware,
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Use release firmware instead")
            }
        }
    }
    if (state.phase == FirmwareFlashingPhase.Ready ||
        (state.phase == FirmwareFlashingPhase.Error && state.firmwareName != null && state.deviceName != null)
    ) {
        val selectionKey = listOf(state.deviceName, state.message, state.selectedImage?.fileName)
        var position by rememberSaveable(selectionKey) { mutableStateOf(0f) }
        var submitted by rememberSaveable(selectionKey) { mutableStateOf(false) }
        Text(
            "Put the ESP32-C5 into boot mode before flashing: hold the BOOT button while connecting or resetting the board, and keep it held until flashing starts. Keep USB connected until verification finishes.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.tertiary,
            fontWeight = FontWeight.SemiBold,
        )
        TxApprovalSlider(
            position = position,
            onPositionChange = {
                position = it
                if (!submitted && it >= 0.995f) {
                    submitted = true
                    position = 1f
                    onFlash()
                }
            },
            enabled = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("flash_receiver_slider"),
        )
    }
    FlashingLogCard(log)
}

@Composable
private fun FlashingDetail(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, modifier = Modifier.width(88.dp), fontWeight = FontWeight.SemiBold)
        Text(value, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FirmwareReleaseDropdown(
    releases: List<FirmwareRelease>,
    selectedTag: String?,
    loading: Boolean,
    enabled: Boolean,
    onSelect: (FirmwareRelease) -> Unit,
    onRefresh: () -> Unit,
) {
    ChoiceDropdown(
        title = "Firmware release",
        items = releases,
        selected = releases.firstOrNull { it.tag == selectedTag },
        itemText = FirmwareRelease::tag,
        placeholder = when {
            loading && releases.isEmpty() -> "Loading releases…"
            releases.isEmpty() -> "No releases available"
            else -> "Select a release"
        },
        enabled = enabled,
        onSelect = onSelect,
        fieldLabel = "Version",
        trailing = {
            IconButton(onClick = onRefresh, enabled = !loading) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Reload release list")
            }
        },
    )
}

/** A read-only dropdown over [items]; [placeholder] shows while nothing is selected. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> ChoiceDropdown(
    title: String,
    items: List<T>,
    selected: T?,
    itemText: (T) -> String,
    placeholder: String,
    enabled: Boolean,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    fieldLabel: String = title,
    supporting: String? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectable = enabled && items.isNotEmpty()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ExposedDropdownMenuBox(
                expanded = expanded && selectable,
                onExpandedChange = { if (selectable) expanded = it },
                modifier = Modifier.weight(1f),
            ) {
                OutlinedTextField(
                    value = selected?.let(itemText) ?: placeholder,
                    onValueChange = {},
                    readOnly = true,
                    enabled = selectable,
                    label = { Text(fieldLabel) },
                    supportingText = supporting?.let { { Text(it) } },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded && selectable) },
                    modifier = Modifier
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = selectable)
                        .fillMaxWidth(),
                )
                ExposedDropdownMenu(expanded = expanded && selectable, onDismissRequest = { expanded = false }) {
                    items.forEach { item ->
                        DropdownMenuItem(
                            text = { Text(itemText(item)) },
                            onClick = {
                                expanded = false
                                onSelect(item)
                            },
                            trailingIcon = {
                                if (item == selected) {
                                    Icon(Icons.Rounded.Check, contentDescription = stringResource(R.string.flash_selected_content_description))
                                }
                            },
                        )
                    }
                }
            }
            trailing?.invoke()
        }
    }
}

@Composable
private fun FlashingLogCard(log: List<FirmwareFlashLogEntry>) {
    var showAll by rememberSaveable { mutableStateOf(false) }
    val visible = if (showAll) log else log.take(6)
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = CitsTheme.colors.card),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Flashing log",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (log.size > 6) {
                    TextButton(onClick = { showAll = !showAll }) {
                        Text(if (showAll) "Show recent" else "View all (${log.size})")
                    }
                }
            }
            if (log.isEmpty()) {
                Text(
                    "No flashing activity yet. Open this page to look up a firmware release.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            } else {
                val entries = FirmwareFlashLog.toActivityEntries(visible)
                entries.forEachIndexed { index, entry ->
                    ActivityRow(entry)
                    if (index != entries.lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}
