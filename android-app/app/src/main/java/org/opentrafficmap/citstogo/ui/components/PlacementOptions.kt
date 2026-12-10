package org.opentrafficmap.citstogo.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.data.PhonePlacement

/** Mounted or carried, each with why it matters. */
@Composable
internal fun PlacementOptions(selected: PhonePlacement, onSelect: (PhonePlacement) -> Unit) {
    Column(Modifier.selectableGroup()) {
        listOf(
            Triple(PhonePlacement.Mounted, R.string.placement_mounted, R.string.placement_mounted_description),
            Triple(PhonePlacement.Carried, R.string.placement_carried, R.string.placement_carried_description),
        ).forEach { (placement, title, description) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("placement_${placement.name}")
                    .selectable(selected = selected == placement, role = Role.RadioButton, onClick = { onSelect(placement) })
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected == placement, onClick = null)
                Column(Modifier.padding(start = 12.dp)) {
                    Text(stringResource(title), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
