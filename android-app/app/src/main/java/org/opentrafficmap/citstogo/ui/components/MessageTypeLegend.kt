package org.opentrafficmap.citstogo.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.protocol.ItsPacketType

internal const val MESSAGE_TYPE_LEGEND_BUTTON_TAG = "message_type_legend_button"
internal const val MESSAGE_TYPE_LEGEND_DIALOG_TAG = "message_type_legend_dialog"

/** One line of the legend; a null [type] is the bucket for unrecognised frames. */
internal data class MessageTypeLegendEntry(
    val type: ItsPacketType?,
    @param:StringRes val fullName: Int?,
    @param:StringRes val description: Int,
)

/** Every known message type in protocol order, then the bucket for unrecognised frames. */
internal fun messageTypeLegendEntries(): List<MessageTypeLegendEntry> =
    ItsPacketType.entries.map { type ->
        // Exhaustive `when`: a new message type does not compile until it has a legend text.
        val (fullName, description) = when (type) {
            ItsPacketType.DENM -> R.string.legend_denm_name to R.string.legend_denm_description
            ItsPacketType.CAM -> R.string.legend_cam_name to R.string.legend_cam_description
            ItsPacketType.SPATEM -> R.string.legend_spatem_name to R.string.legend_spatem_description
            ItsPacketType.MAPEM -> R.string.legend_mapem_name to R.string.legend_mapem_description
            ItsPacketType.IVIM -> R.string.legend_ivim_name to R.string.legend_ivim_description
            ItsPacketType.SREM -> R.string.legend_srem_name to R.string.legend_srem_description
            ItsPacketType.SSEM -> R.string.legend_ssem_name to R.string.legend_ssem_description
        }
        MessageTypeLegendEntry(type, fullName, description)
    } + MessageTypeLegendEntry(null, null, R.string.legend_other_description)

/** Info button that opens the message type legend. */
@Composable
internal fun MessageTypeLegendButton(modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = modifier.testTag(MESSAGE_TYPE_LEGEND_BUTTON_TAG)) {
        Icon(
            imageVector = Icons.Outlined.Info,
            contentDescription = stringResource(R.string.legend_open),
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.secondary,
        )
    }
    if (open) MessageTypeLegendDialog(onDismiss = { open = false })
}

@Composable
internal fun MessageTypeLegendDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(MESSAGE_TYPE_LEGEND_DIALOG_TAG),
        title = { Text(stringResource(R.string.legend_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.legend_intro), style = MaterialTheme.typography.bodyMedium)
                messageTypeLegendEntries().forEach { entry -> LegendEntry(entry) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.legend_close)) } },
    )
}

@Composable
private fun LegendEntry(entry: MessageTypeLegendEntry) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = entry.type?.label ?: stringResource(R.string.pipeline_message_other),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() },
        )
        entry.fullName?.let { name ->
            Text(stringResource(name), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
        }
        Text(stringResource(entry.description), style = MaterialTheme.typography.bodyMedium)
    }
}
