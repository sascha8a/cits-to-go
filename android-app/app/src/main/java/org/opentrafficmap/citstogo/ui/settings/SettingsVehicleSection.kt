package org.opentrafficmap.citstogo.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.cam.VehicleDimensions
import org.opentrafficmap.citstogo.data.PhonePlacement
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.ui.components.PlacementOptions
import org.opentrafficmap.citstogo.ui.components.VehicleProfileIcon

@Composable
internal fun VehicleTypeCard(
    sremProfile: SremProfile,
    onSremProfileChange: (SremProfile) -> Unit,
    length: String,
    onLengthChange: (String) -> Unit,
    width: String,
    onWidthChange: (String) -> Unit,
    trailer: VehicleDimensions.Trailer,
    onTrailerChange: (VehicleDimensions.Trailer) -> Unit,
    placement: PhonePlacement,
    onPlacementChange: (PhonePlacement) -> Unit,
) {
    SettingsSection(
        leading = {
            // Follows the trailer choice at once, before Save.
            VehicleProfileIcon(sremProfile, trailer = trailer != VehicleDimensions.Trailer.NONE, size = 40.dp)
        },
        title = "Vehicle Type",
        subtitle = "Used for CAM broadcasts and SREM requests",
    ) {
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
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp),
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp)
                    .height(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    sremProfile.displayName,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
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
                    tint = MaterialTheme.colorScheme.primary,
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
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outline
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Text(stringResource(R.string.placement_title), style = MaterialTheme.typography.titleSmall)
        PlacementOptions(placement, onPlacementChange)
    }
}

/** [trailer] is null for profiles without a trailer setting. */
@Composable
private fun VehicleDimensionsFields(
    length: String,
    onLengthChange: (String) -> Unit,
    width: String,
    onWidthChange: (String) -> Unit,
    trailer: VehicleDimensions.Trailer?,
    onTrailerChange: (VehicleDimensions.Trailer) -> Unit,
) {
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
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (trailer != null) VehicleTrailerOptions(trailer = trailer, onTrailerChange = onTrailerChange)
    }
}

@Composable
private fun VehicleTrailerOptions(
    trailer: VehicleDimensions.Trailer,
    onTrailerChange: (VehicleDimensions.Trailer) -> Unit,
    options: List<VehicleDimensions.Trailer> = VehicleDimensions.Trailer.entries,
) {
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
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
