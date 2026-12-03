package org.opentrafficmap.citstogo.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.transport.UsbSupport

internal const val USB_NO_RECEIVER_TAG = "usb_no_receiver"
internal const val USB_CONFIRM_FOREIGN_TAG = "usb_confirm_foreign"
internal fun usbDeviceTag(name: String) = "usb_device_$name"

/**
 * The attached USB devices as a single choice. Devices of other vendors are listed apart and have to be
 * confirmed: opening one can disturb whatever else is using it.
 */
@Composable
internal fun UsbDeviceSelector(
    devices: List<UsbDeviceOption>,
    selectedName: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmingName by rememberSaveable { mutableStateOf<String?>(null) }
    val (supported, others) = devices.partition { it.support.automatic }
    Column(modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (supported.isEmpty()) {
            Text(stringResource(R.string.usb_no_receiver), Modifier.testTag(USB_NO_RECEIVER_TAG))
        }
        supported.forEach { device ->
            UsbDeviceRow(device, device.name == selectedName) { onSelect(device.name) }
        }
        if (others.isNotEmpty()) {
            Text(
                stringResource(R.string.usb_other_devices),
                modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                color = MaterialTheme.colorScheme.secondary,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        others.forEach { device ->
            val selected = device.name == selectedName
            UsbDeviceRow(device, selected) { if (!selected) confirmingName = device.name }
        }
    }
    // Looked up again so that the question goes away with the device.
    others.firstOrNull { it.name == confirmingName }?.let { device ->
        AlertDialog(
            onDismissRequest = { confirmingName = null },
            title = { Text(stringResource(R.string.usb_foreign_title)) },
            text = { Text(stringResource(R.string.usb_foreign_message, device.label)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingName = null
                        onSelect(device.name)
                    },
                    modifier = Modifier.testTag(USB_CONFIRM_FOREIGN_TAG),
                ) { Text(stringResource(R.string.usb_foreign_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingName = null }) { Text(stringResource(R.string.usb_foreign_cancel)) }
            },
        )
    }
}

@Composable
private fun UsbDeviceRow(device: UsbDeviceOption, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(usbDeviceTag(device.name))
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 12.dp)) {
            Text(device.label, fontWeight = FontWeight.Medium)
            val kind = when (device.support) {
                UsbSupport.Receiver -> stringResource(R.string.usb_kind_receiver)
                UsbSupport.Espressif -> stringResource(R.string.usb_kind_espressif)
                UsbSupport.Unsupported -> stringResource(R.string.usb_kind_unsupported)
            }
            val ids = "%04x:%04x \u00b7 %s".format(device.vendorId, device.productId, device.name)
            Text("$kind \u00b7 $ids", color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.bodySmall)
            if (!device.hasPermission) {
                Text(
                    stringResource(R.string.usb_permission_needed),
                    color = MaterialTheme.colorScheme.secondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
