package org.opentrafficmap.citstogo.ui.stations

import org.opentrafficmap.citstogo.ui.StationsUiState

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.opentrafficmap.citstogo.station.DiscoveredStation
import org.opentrafficmap.citstogo.station.StationColumn
import org.opentrafficmap.citstogo.station.StationColumnKind
import org.opentrafficmap.citstogo.station.StationTableState
import org.opentrafficmap.citstogo.station.StationTime
import org.opentrafficmap.citstogo.ui.components.MessageTypeLegendButton
import org.opentrafficmap.citstogo.ui.theme.CitsTheme
import org.opentrafficmap.citstogo.R

/** Sortable, filterable, resizable table of discovered stations. */
@Composable
internal fun DiscoveredStationsPage(
    state: StationsUiState,
    onTableStateChange: (StationTableState) -> Unit,
    onColumnWidthChange: (StationColumn, Int) -> Unit,
    onColumnWidthChangeFinished: () -> Unit,
    onClearStations: (includeRoadSideUnits: Boolean) -> Unit,
    onShowOnMap: (DiscoveredStation) -> Unit,
    modifier: Modifier = Modifier,
) {
    val stations = state.stations
    val tableState = state.table
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }
    // Not keyed on widths, so resizing a column does not re-sort.
    val rows = remember(stations, tableState.filters, tableState.sortColumn, tableState.sortDescending, nowMs) {
        tableState.rows(stations, nowMs)
    }
    val columnWidths = rememberColumnWidths(rows, tableState)
    var filterColumn by remember { mutableStateOf<StationColumn?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    val columnsState = rememberScrollState()
    val stripedColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        StationTableToolbar(
            total = stations.size,
            shown = rows.size,
            tableState = tableState,
            onReset = { onTableStateChange(StationTableState.DEFAULT) },
            onClear = { confirmClear = true },
            onDropFilter = { column -> onTableStateChange(tableState.withoutFilter(column)) },
            onAutoWidth = { column -> onTableStateChange(tableState.withoutWidth(column)) },
        )
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
            shape = RoundedCornerShape(10.dp),
            colors = CardDefaults.cardColors(containerColor = CitsTheme.colors.card),
        ) {
            StationTableHeaderRow(
                tableState = tableState,
                widths = columnWidths,
                columnsState = columnsState,
                onSort = { column -> onTableStateChange(tableState.sortedBy(column)) },
                onFilter = { column -> filterColumn = column },
                onWidthChange = { column, width -> onColumnWidthChange(column, width) },
                onWidthChangeFinished = onColumnWidthChangeFinished,
                onAutoWidth = { column -> onTableStateChange(tableState.withoutWidth(column)) },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            when {
                stations.isEmpty() -> StationTableMessage(
                    "No stations yet",
                    "Start a capture or replay a PCAP to populate this table.",
                )
                rows.isEmpty() -> StationTableMessage(
                    "No station matches",
                    "Relax the filters or press Reset to see all ${stations.size} discovered stations.",
                )
                else -> LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    itemsIndexed(rows, key = { _, station -> station.macAddress }) { index, station ->
                        StationTableRow(
                            station = station,
                            tableState = tableState,
                            widths = columnWidths,
                            columnsState = columnsState,
                            nowMs = nowMs,
                            striped = index % 2 == 1,
                            stripedColor = stripedColor,
                            onShowOnMap = onShowOnMap,
                        )
                    }
                }
            }
        }
    }

    filterColumn?.let { column ->
        StationFilterDialog(
            column = column,
            initialFilter = tableState.filters[column],
            onApply = { filter ->
                onTableStateChange(tableState.withFilter(column, filter))
                filterColumn = null
            },
            onClear = {
                onTableStateChange(tableState.withoutFilter(column))
                filterColumn = null
            },
            onDismiss = { filterColumn = null },
        )
    }

    if (confirmClear) {
        // RSUs feed the map history, so they are kept by default.
        var includeRoadSideUnits by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Delete discovered stations?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(
                            if (includeRoadSideUnits) R.string.clear_stations_all else R.string.clear_stations_keep_road_side_units,
                        ),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(
                                value = includeRoadSideUnits,
                                role = Role.Checkbox,
                                onValueChange = { includeRoadSideUnits = it },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = includeRoadSideUnits, onCheckedChange = null)
                        Text(
                            stringResource(R.string.clear_stations_include_road_side_units),
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClearStations(includeRoadSideUnits)
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun StationTableToolbar(
    total: Int,
    shown: Int,
    tableState: StationTableState,
    onReset: () -> Unit,
    onClear: () -> Unit,
    onDropFilter: (StationColumn) -> Unit,
    onAutoWidth: (StationColumn) -> Unit,
) {
    val overrides = buildList {
        tableState.filters.forEach { (column, filter) ->
            add("${column.title}: ${filter.summary}" to { onDropFilter(column) })
        }
        tableState.widths.forEach { (column, width) ->
            add("${column.title}: fixed ${width} dp" to { onAutoWidth(column) })
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (shown == total) "$total stations" else "$shown of $total stations",
                modifier = Modifier.weight(1f),
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.secondary,
            )
            TextButton(onClick = onReset) { Text("Reset", fontSize = 14.sp) }
            TextButton(onClick = onClear) { Text("Clear list", fontSize = 14.sp) }
            MessageTypeLegendButton()
        }
        if (overrides.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                overrides.forEach { (label, remove) ->
                    StationFilterChip(label = label, onRemove = remove)
                }
            }
        }
    }
}

@Composable
private fun StationFilterChip(
    label: String,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.primaryContainer)
            .clickable(onClick = onRemove)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = "Remove $label",
            modifier = Modifier.size(13.dp),
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

@Composable
private fun StationTableHeaderRow(
    tableState: StationTableState,
    widths: Map<StationColumn, Dp>,
    columnsState: ScrollState,
    onSort: (StationColumn) -> Unit,
    onFilter: (StationColumn) -> Unit,
    onWidthChange: (StationColumn, Int) -> Unit,
    onWidthChangeFinished: () -> Unit,
    onAutoWidth: (StationColumn) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(columnsState)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        StationColumn.ordered.forEach { column ->
            StationTableHeaderCell(
                column = column,
                width = widths.getValue(column),
                sorted = tableState.sortColumn == column,
                sortDescending = tableState.sortDescending,
                filtered = tableState.filters.containsKey(column),
                resized = tableState.widths.containsKey(column),
                onClick = { onSort(column) },
                onFilterClick = { onFilter(column) },
                onWidthChange = { width -> onWidthChange(column, width) },
                onWidthChangeFinished = onWidthChangeFinished,
                onAutoWidth = { onAutoWidth(column) },
            )
        }
    }
}

@Composable
private fun StationTableHeaderCell(
    column: StationColumn,
    width: Dp,
    sorted: Boolean,
    sortDescending: Boolean,
    filtered: Boolean,
    resized: Boolean,
    onClick: () -> Unit,
    onFilterClick: () -> Unit,
    onWidthChange: (Int) -> Unit,
    onWidthChangeFinished: () -> Unit,
    onAutoWidth: () -> Unit,
) {
    val accentColor = if (sorted || filtered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier = Modifier
            .width(width)
            .clip(RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(start = 8.dp, end = 2.dp, top = 7.dp, bottom = 7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = column.title,
                modifier = Modifier.weight(1f),
                fontSize = 11.sp,
                lineHeight = 13.sp,
                fontWeight = if (sorted) FontWeight.SemiBold else FontWeight.Medium,
                color = accentColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = when {
                    !sorted -> Icons.Rounded.SwapVert
                    sortDescending -> Icons.Rounded.ArrowDownward
                    else -> Icons.Rounded.ArrowUpward
                },
                contentDescription = when {
                    !sorted -> "Sort by ${column.title}"
                    sortDescending -> "${column.title}: highest first"
                    else -> "${column.title}: lowest first"
                },
                modifier = Modifier.size(13.dp),
                tint = accentColor.copy(alpha = if (sorted) 1f else 0.45f),
            )
            Spacer(Modifier.width(2.dp))
            if (column.filterable) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(onClick = onFilterClick),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FilterAlt,
                        contentDescription = "Filter ${column.title}",
                        modifier = Modifier.size(14.dp),
                        tint = if (filtered) MaterialTheme.colorScheme.primary else accentColor.copy(alpha = 0.45f),
                    )
                }
            }
            StationColumnResizeHandle(
                column = column,
                width = width,
                resized = resized,
                onWidthChange = onWidthChange,
                onWidthChangeFinished = onWidthChangeFinished,
                onAutoWidth = onAutoWidth,
            )
        }
    }
}

/**
 * Drag to resize, tap to reset. The drag accumulates locally because [width] is clamped and can lag
 * a frame behind the finger.
 */
@Composable
private fun StationColumnResizeHandle(
    column: StationColumn,
    width: Dp,
    resized: Boolean,
    onWidthChange: (Int) -> Unit,
    onWidthChangeFinished: () -> Unit,
    onAutoWidth: () -> Unit,
) {
    val liveWidth = rememberUpdatedState(width)
    var dragged by remember(column) { mutableStateOf(width) }
    Box(
        modifier = Modifier
            .padding(start = 4.dp)
            .size(width = RESIZE_HANDLE_WIDTH_DP.dp, height = 24.dp)
            .clip(RoundedCornerShape(3.dp))
            .semantics { contentDescription = "Resize ${column.title}" }
            .combinedClickable(onClick = onAutoWidth)
            .pointerInput(column) {
                detectHorizontalDragGestures(
                    onDragStart = { dragged = liveWidth.value },
                    onDragCancel = onWidthChangeFinished,
                    onDragEnd = onWidthChangeFinished,
                ) { _, dragAmountPx ->
                    dragged = (dragged + dragAmountPx.toDp())
                        .coerceIn(column.minWidthDp.dp, StationColumn.MAX_WIDTH_DP.dp)
                    onWidthChange(dragged.value.roundToInt())
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = 2.dp, height = 16.dp)
                .background(
                    if (resized) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)
                    } else {
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
                    },
                    RoundedCornerShape(1.dp),
                ),
        )
    }
}

@Composable
private fun StationTableRow(
    station: DiscoveredStation,
    tableState: StationTableState,
    widths: Map<StationColumn, Dp>,
    columnsState: ScrollState,
    nowMs: Long,
    striped: Boolean,
    stripedColor: Color,
    onShowOnMap: (DiscoveredStation) -> Unit,
) {
    val background = if (striped) Modifier.background(stripedColor) else Modifier
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(columnsState)
            .then(background),
    ) {
        StationColumn.ordered.forEach { column ->
            StationTableCell(
                column = column,
                station = station,
                width = widths.getValue(column),
                sorted = tableState.sortColumn == column,
                nowMs = nowMs,
                onShowOnMap = onShowOnMap,
            )
        }
    }
}

@Composable
private fun StationTableCell(
    column: StationColumn,
    station: DiscoveredStation,
    width: Dp,
    sorted: Boolean,
    nowMs: Long,
    onShowOnMap: (DiscoveredStation) -> Unit,
) {
    val text = column.display(station)
    val missing = text == StationColumn.MISSING
    // Double tap on a position shows it on the map.
    val showOnMapLabel = stringResource(R.string.show_on_map)
    val currentStation by rememberUpdatedState(station)
    val currentOnShowOnMap by rememberUpdatedState(onShowOnMap)
    val onMap = column.kind == StationColumnKind.Position &&
        station.latitudeE7 != null &&
        station.longitudeE7 != null
    val zeroPacketType = column.packetType != null && station.typeCounts[column.packetType] == null
    Box(
        modifier = Modifier
            .width(width)
            .then(
                if (onMap) {
                    Modifier
                        .pointerInput(station.macAddress) {
                            detectTapGestures(onDoubleTap = { currentOnShowOnMap(currentStation) })
                        }
                        .semantics(mergeDescendants = true) {
                            role = Role.Button
                            onClick(label = showOnMapLabel) {
                                onShowOnMap(station)
                                true
                            }
                        }
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        Column {
            Text(
                text = text,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                fontFamily = if (column in MONOSPACE_COLUMNS) FontFamily.Monospace else FontFamily.Default,
                fontWeight = if (sorted) FontWeight.Medium else FontWeight.Normal,
                color = when {
                    zeroPacketType || missing -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                    onMap -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val caption = if (column === StationColumn.lastSeen && station.lastSeenMs > 0L) {
                StationTime.ago(station.lastSeenMs, nowMs)
            } else {
                null
            }
            if (caption != null) {
                Text(
                    text = caption,
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun StationTableMessage(title: String, detail: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 26.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        Text(detail, fontSize = 13.sp, color = MaterialTheme.colorScheme.secondary)
    }
}
