package org.opentrafficmap.citstogo.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.opentrafficmap.citstogo.livemap.LiveMapModel
import org.opentrafficmap.citstogo.livemap.MapStationTimeout
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.ui.components.citsSwitchColors
import org.opentrafficmap.citstogo.ui.theme.ThemeMode

@Composable
internal fun MapCard(
    stationTimeoutSeconds: String,
    onStationTimeoutSecondsChange: (String) -> Unit,
    historyDays: String,
    onHistoryDaysChange: (String) -> Unit,
) {
    val range = MapStationTimeout.RANGE_SECONDS

    SettingsSection(
        leading = { SectionIcon(Icons.Rounded.Map, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer) },
        title = "Map",
        subtitle = "Received stations and DENM events",
    ) {
        OutlinedTextField(
            value = stationTimeoutSeconds,
            onValueChange = onStationTimeoutSecondsChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.map_stale_after_label)) },
            placeholder = { Text(MapStationTimeout.DEFAULT_SECONDS.toString()) },
            suffix = { Text(stringResource(R.string.map_stale_after_suffix)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            supportingText = {
                Text(
                    stringResource(
                        R.string.map_stale_after_supporting,
                        LiveMapModel.STATION_REMOVAL_FACTOR, range.first, range.last,
                    ),
                )
            },
            trailingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Schedule,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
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
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            },
        )
    }
}

/** Applies at once, like the other switches: it also changes what CAM and SREM transmit. */
@Composable
internal fun LocationCard(
    smoothPosition: Boolean,
    onSmoothPositionChange: (Boolean) -> Unit,
) {
    SettingsSection(
        leading = { SectionIcon(Icons.Rounded.MyLocation, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer) },
        title = stringResource(R.string.settings_location_title),
        subtitle = stringResource(R.string.settings_location_subtitle),
    ) {
        SettingToggleRow(
            title = stringResource(R.string.settings_smooth_position),
            description = stringResource(R.string.settings_smooth_position_description),
            checked = smoothPosition,
            onCheckedChange = onSmoothPositionChange,
        )
    }
}

@Composable
internal fun AppearanceCard(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    displayAlwaysOnEnabled: Boolean,
    onDisplayAlwaysOnEnabledChange: (Boolean) -> Unit,
) {
    SettingsSection(
        leading = { SectionIcon(Icons.Rounded.Palette, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer) },
        title = "Appearance",
        subtitle = "Choose the colour theme and display behaviour.",
    ) {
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
            color = MaterialTheme.colorScheme.outlineVariant,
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

@Composable
private fun ThemeOptionRow(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {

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
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Text(
            label,
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        RadioButton(
            selected = selected,
            onClick = onSelect,
        )
    }
}

@Composable
internal fun NotificationsCard(
    stationDiscoveryNotificationEnabled: Boolean,
    onStationDiscoveryNotificationChange: (Boolean) -> Unit,
    appUpdateNotificationEnabled: Boolean,
    onAppUpdateNotificationChange: (Boolean) -> Unit,
) {
    SettingsSection(
        leading = { SectionIcon(Icons.Rounded.Notifications, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer) },
        title = "Notifications",
        subtitle = "Choose when the app alerts you outside the foreground.",
    ) {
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

/**
 * Battery optimisation status. Optimised apps have their wake lock ignored, which drops the receiver
 * link with the screen off. Opens the settings list, since Play restricts the direct request intent.
 */
@Composable
internal fun BatteryCard(
    optimizationIgnored: Boolean,
    onOpenSettings: () -> Unit,
) {
    SettingsSection(
        leading = { SectionIcon(Icons.Rounded.BatteryChargingFull, MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.tertiaryContainer) },
        title = "Background running",
        subtitle = "A capture keeps the receiver polled with a wake lock, and battery optimisation ignores it. " +
            "Allow unrestricted battery use to keep capturing with the screen off.",
        divider = false,
    ) {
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
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.primary,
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

@Composable
internal fun DebugCard(
    debugMenuEnabled: Boolean,
    onDebugMenuEnabledChange: (Boolean) -> Unit,
) {
    SettingsSection(
        leading = { SectionIcon(Icons.Rounded.Build, MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.tertiaryContainer) },
        title = stringResource(R.string.debug_title),
        subtitle = stringResource(R.string.debug_description),
        trailing = {
            Switch(
                checked = debugMenuEnabled,
                onCheckedChange = onDebugMenuEnabledChange,
                colors = citsSwitchColors(),
            )
        },
        divider = false,
    ) {

    }
}
