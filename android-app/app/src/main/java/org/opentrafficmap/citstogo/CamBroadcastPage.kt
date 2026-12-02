package org.opentrafficmap.citstogo

import org.opentrafficmap.citstogo.data.*
import org.opentrafficmap.citstogo.srem.SremProfile
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import org.opentrafficmap.citstogo.cam.CamInterval

@Composable
fun CamBroadcastPage(
    status: SessionRuntime,
    logLine: String,
    intervalMs: String,
    onIntervalChange: (String) -> Unit,
    debugMenuEnabled: Boolean,
    randomizationEnabled: Boolean,
    onRandomizationEnabledChange: (Boolean) -> Unit,
    randomizationIntervalSeconds: String,
    onRandomizationIntervalChange: (String) -> Unit,
    onConfigure: (Boolean) -> Unit,
    vehicleProfile: SremProfile,
    trailerProfiles: Set<SremProfile>,
    onVehicleProfileChange: (SremProfile) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        VehicleProfileSelector(
            profile = vehicleProfile,
            trailerProfiles = trailerProfiles,
            onProfileChange = onVehicleProfileChange,
        )
        CamPanel(
            status = status,
            intervalMs = intervalMs,
            onIntervalChange = onIntervalChange,
            debugMenuEnabled = debugMenuEnabled,
            onConfigure = onConfigure,
        )
        // The interval is the one field a stress test drives below the standard, so the warning goes
        // next to it and follows what is typed rather than what was last started.
        if (CamInterval.outsideStandard(intervalMs)) {
            CamStressIntervalCard(debugMenuEnabled = debugMenuEnabled)
        }
        CamPrivacyPanel(
            status = status,
            randomizationEnabled = randomizationEnabled,
            onRandomizationEnabledChange = onRandomizationEnabledChange,
            randomizationIntervalSeconds = randomizationIntervalSeconds,
            onRandomizationIntervalChange = onRandomizationIntervalChange,
        )
    }
    if (logLine.isNotBlank() || status.lastError.isNotBlank()) {
        EventLog(logLine, status.lastError)
    }
}

@Composable
private fun CamPanel(
    status: SessionRuntime,
    intervalMs: String,
    onIntervalChange: (String) -> Unit,
    debugMenuEnabled: Boolean,
    onConfigure: (Boolean) -> Unit,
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
                        imageVector = Icons.Rounded.Sensors,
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
                        "CAM broadcast",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface)),
                    )
                }
            }

            HorizontalDivider(
                color = Color(ContextCompat.getColor(context, R.color.divider)),
                modifier = Modifier.padding(vertical = 4.dp),
            )

            OutlinedTextField(
                value = intervalMs,
                onValueChange = onIntervalChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                enabled = !status.tx.camEnabled,
                label = { Text("Broadcast interval") },
                suffix = { Text("ms") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = { CamIntervalRange(debugMenuEnabled) },
            )

            Button(
                onClick = { onConfigure(!status.tx.camEnabled) },
                enabled = status.source.connected,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(12.dp),
                colors = if (status.tx.camEnabled) {
                    ButtonDefaults.buttonColors(containerColor = Color(ContextCompat.getColor(context, R.color.error)))
                } else {
                    ButtonDefaults.buttonColors()
                },
            ) {
                Text(
                    if (status.tx.camEnabled) "Stop CAM broadcast" else "Start CAM broadcast",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun CamIntervalRange(debugMenuEnabled: Boolean) {
    val standardRange = CamInterval.rangeMs(stressTestEnabled = false)
    val allowedRange = CamInterval.rangeMs(debugMenuEnabled)
    if (allowedRange == standardRange) {
        Text(stringResource(R.string.cam_interval_range, standardRange.first, standardRange.last))
    } else {
        Text(
            stringResource(
                R.string.cam_interval_range_stress,
                allowedRange.first,
                allowedRange.last,
                standardRange.first,
                standardRange.last,
            ),
        )
    }
}

/**
 * The red notice for an interval the standard does not allow. It answers the number in the field, so
 * it appears while that number is typed and disappears again before anything is ever transmitted;
 * [debugMenuEnabled] only says whether the number is one Start would honour.
 */
@Composable
private fun CamStressIntervalCard(debugMenuEnabled: Boolean) {
    val context = LocalContext.current

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(CAM_INTERVAL_STRESS_WARNING_TAG),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color(ContextCompat.getColor(context, R.color.error_container)),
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
                        .background(Color(ContextCompat.getColor(context, R.color.error))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = Color(ContextCompat.getColor(context, R.color.on_error)),
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                ) {
                    Text(
                        stringResource(R.string.cam_interval_stress_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(ContextCompat.getColor(context, R.color.on_error_container)),
                    )
                    Text(
                        stringResource(R.string.cam_interval_stress_body, CamInterval.STANDARD_MIN_MS),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(ContextCompat.getColor(context, R.color.on_error_container)),
                    )
                }
            }
            Text(
                if (debugMenuEnabled) {
                    stringResource(R.string.cam_interval_stress_from_debug_menu)
                } else {
                    stringResource(
                        R.string.cam_interval_stress_needs_debug_menu,
                        CamInterval.STANDARD_MIN_MS,
                    )
                },
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = Color(ContextCompat.getColor(context, R.color.on_error_container)),
            )
        }
    }
}

@Composable
private fun CamPrivacyPanel(
    status: SessionRuntime,
    randomizationEnabled: Boolean,
    onRandomizationEnabledChange: (Boolean) -> Unit,
    randomizationIntervalSeconds: String,
    onRandomizationIntervalChange: (String) -> Unit,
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
                        imageVector = Icons.Rounded.Shuffle,
                        contentDescription = null,
                        tint = if (randomizationEnabled) {
                            Color(ContextCompat.getColor(context, R.color.secondary))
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
                    // The switch cannot be moved while a broadcast runs, so the words fade with it.
                    val rowAlpha = if (status.tx.camEnabled) DisabledContentAlpha else 1f
                    Text(
                        "Address randomization",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface)).copy(alpha = rowAlpha),
                    )
                    Text(
                        "Broadcast with a new random MAC address, station ID, and sequence counters",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface_variant)).copy(alpha = rowAlpha),
                    )
                }
                Switch(
                    checked = randomizationEnabled,
                    onCheckedChange = onRandomizationEnabledChange,
                    enabled = !status.tx.camEnabled,
                    colors = citsSwitchColors(context),
                )
            }

            HorizontalDivider(
                color = Color(ContextCompat.getColor(context, R.color.divider)),
                modifier = Modifier.padding(vertical = 4.dp),
            )

            OutlinedTextField(
                value = randomizationIntervalSeconds,
                onValueChange = onRandomizationIntervalChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                enabled = !status.tx.camEnabled && randomizationEnabled,
                label = { Text("Randomize every") },
                placeholder = { Text("60") },
                suffix = { Text("s") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = { Text("Allowed range: 1–600 s") },
            )
        }
    }
}

/** Finds the warning about an interval below the standard. See [CamStressIntervalCard]. */
internal const val CAM_INTERVAL_STRESS_WARNING_TAG = "cam_interval_stress_warning"
