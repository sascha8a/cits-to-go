package org.opentrafficmap.citstogo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LocationSearching
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.opentrafficmap.citstogo.livemap.MapPresentation
import org.opentrafficmap.citstogo.livemap.MarkerDetails
import org.opentrafficmap.citstogo.livemap.MarkerRef
import org.opentrafficmap.citstogo.station.DiscoveredStation
import org.opentrafficmap.citstogo.ui.MapUiState

/** Page controls and marker selection; MapLibre owns only the surface underneath them. */
@Composable
internal fun MapPage(
    state: MapUiState,
    onHistoryShownChange: (Boolean) -> Unit,
    focusStation: DiscoveredStation?,
    onFocusStationCleared: () -> Unit,
    darkTheme: Boolean,
    modifier: Modifier = Modifier,
) {
    val historyShown = state.historyShown
    val historyDays = state.historyDays
    val receiving = state.receiving
    val frame = rememberMapPresentation(state)
    val focus = frame.focus(focusStation)
    var follow by rememberSaveable { mutableStateOf(true) }
    var selected by remember { mutableStateOf<MarkerRef?>(null) }
    var surface by remember { mutableStateOf(MapSurfaceStatus()) }
    val details = frame.details(selected, focusStation)
    LaunchedEffect(selected, details == null) {
        if (details == null) selected = null
    }

    Box(modifier.fillMaxSize()) {
        MapLibreSurface(
            frame = frame,
            focus = focus,
            currentPosition = state.position,
            ownVehicleProfile = state.ownVehicleProfile,
            ownTrailer = state.ownTrailer,
            follow = follow,
            darkTheme = darkTheme,
            onFollowChange = { follow = it },
            onMarkerTap = { tapped ->
                if (tapped !is MarkerRef.Focus) onFocusStationCleared()
                selected = tapped
            },
            onFocusShown = { selected = MarkerRef.Focus(it) },
            onStatusChange = { surface = it },
            modifier = Modifier.fillMaxSize(),
        )
        val hint = when {
            surface.styleFailed -> "The map needs a data connection. Open the page again to retry."
            frame.liveMap.stations.isNotEmpty() || frame.liveMap.denms.isNotEmpty() -> null
            receiving -> "Waiting for CAMs and DENMs…"
            else -> "Start a capture or a PCAP replay on Home to see stations and DENMs."
        }
        val historyHint = when {
            !historyShown || frame.roadSideUnits.isNotEmpty() -> null
            historyDays > 0 -> pluralStringResource(R.plurals.map_history_none_within_days, historyDays, historyDays)
            else -> stringResource(R.string.map_history_none)
        }
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            hint?.let { MapHint(it) }
            historyHint?.let { MapHint(it) }
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(12.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MapToggleButton(
                active = historyShown,
                onToggle = { onHistoryShownChange(!historyShown) },
                icon = Icons.Rounded.History,
                description = stringResource(if (historyShown) R.string.map_history_hide else R.string.map_history_show),
            )
            if (surface.locationShown) {
                MapToggleButton(
                    active = follow,
                    onToggle = { follow = !follow },
                    icon = if (follow) Icons.Rounded.MyLocation else Icons.Rounded.LocationSearching,
                    description = if (follow) "Stop following my position" else "Follow my position",
                )
            }
            details?.let {
                MarkerDetailsCard(
                    it,
                    onClose = {
                        selected = null
                        onFocusStationCleared()
                    },
                )
            }
            MapAttribution()
        }
    }
}

@Composable
private fun rememberMapPresentation(state: MapUiState): MapPresentation {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latest by rememberUpdatedState(state)
    var presentation by remember { mutableStateOf(MapPresentation.Empty) }
    // History and timeout edits take effect immediately; subsequent ticks update ages and expiry.
    LaunchedEffect(lifecycle, state.historyShown, state.historyDays, state.stationTimeoutMs) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val input = latest
                val nowMs = System.currentTimeMillis()
                presentation = withContext(Dispatchers.Default) {
                    MapPresentation.build(
                        input.snapshot, input.roadSideUnits, input.stationTimeoutMs,
                        input.historyShown, input.historyDays, nowMs,
                    )
                }
                delay(1_000L)
            }
        }
    }
    return presentation
}

@Composable
private fun MapToggleButton(active: Boolean, onToggle: () -> Unit, icon: ImageVector, description: String) {
    val context = LocalContext.current
    SmallFloatingActionButton(
        onClick = onToggle,
        containerColor = if (active) {
            Color(ContextCompat.getColor(context, R.color.primary))
        } else {
            Color(ContextCompat.getColor(context, R.color.card))
        },
        contentColor = if (active) {
            Color(ContextCompat.getColor(context, R.color.on_primary))
        } else {
            Color(ContextCompat.getColor(context, R.color.primary))
        },
    ) {
        Icon(imageVector = icon, contentDescription = description)
    }
}

@Composable
private fun MarkerDetailsCard(details: MarkerDetails, onClose: () -> Unit) {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color(ContextCompat.getColor(context, R.color.card)),
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
    ) {
        Column(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    details.title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(ContextCompat.getColor(context, R.color.on_surface)),
                )
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close details",
                        tint = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            details.rows.forEach { (label, value) ->
                Row(modifier = Modifier.padding(end = 8.dp)) {
                    Text(
                        label,
                        modifier = Modifier.width(132.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
                    )
                    Text(
                        value,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = Color(ContextCompat.getColor(context, R.color.on_surface)),
                    )
                }
            }
        }
    }
}

@Composable
private fun MapHint(text: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Text(
        text,
        modifier = modifier
            .background(Color(ContextCompat.getColor(context, R.color.card)).copy(alpha = 0.9f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        style = MaterialTheme.typography.bodySmall,
        color = Color(ContextCompat.getColor(context, R.color.on_surface_variant)),
    )
}

/** The attribution OpenFreeMap asks for; the links open in the browser. */
@Composable
private fun MapAttribution() {
    val context = LocalContext.current
    val links = TextLinkStyles(SpanStyle(color = Color(ContextCompat.getColor(context, R.color.primary))))
    val text = buildAnnotatedString {
        withLink(LinkAnnotation.Url("https://openfreemap.org", links)) { append("OpenFreeMap") }
        append(" ")
        withLink(LinkAnnotation.Url("https://www.openmaptiles.org/", links)) { append("© OpenMapTiles") }
        append(" Data from ")
        withLink(LinkAnnotation.Url("https://www.openstreetmap.org/copyright", links)) { append("OpenStreetMap") }
    }
    Text(
        text,
        modifier = Modifier
            .background(Color(ContextCompat.getColor(context, R.color.card)).copy(alpha = 0.85f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        style = MaterialTheme.typography.bodySmall,
        color = Color(ContextCompat.getColor(context, R.color.on_surface)),
    )
}
