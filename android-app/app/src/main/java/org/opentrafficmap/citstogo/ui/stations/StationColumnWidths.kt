package org.opentrafficmap.citstogo.ui.stations

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.opentrafficmap.citstogo.station.DiscoveredStation
import org.opentrafficmap.citstogo.station.StationColumn
import org.opentrafficmap.citstogo.station.StationTableState

/** User-set width, or the width of the widest visible cell or header. */
@Composable
internal fun rememberColumnWidths(
    rows: List<DiscoveredStation>,
    tableState: StationTableState,
): Map<StationColumn, Dp> {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val measured = remember(rows, measurer, density) {
        StationColumn.ordered.associateWith { column -> column.fittedWidth(rows, measurer, density) }
    }
    return remember(measured, tableState.widths) {
        StationColumn.ordered.associateWith { column -> tableState.widthOf(column)?.dp ?: measured.getValue(column) }
    }
}

private fun StationColumn.fittedWidth(
    rows: List<DiscoveredStation>,
    measurer: TextMeasurer,
    density: Density,
): Dp {
    var widest = ""
    rows.forEach { station ->
        val text = display(station)
        if (text.length > widest.length) widest = text
    }
    return with(density) {
        val cells = measurer.measure(widest, cellStyleFor(this@fittedWidth)).size.width.toDp() +
            (CELL_HORIZONTAL_PADDING_DP * 2).dp
        // Titles with a space can wrap onto two lines, so they need only about half their width.
        val titleWidth = measurer.measure(title, HEADER_TEXT_STYLE).size.width.toDp()
        val header = (if (' ' in title) titleWidth / 2f else titleWidth) + HEADER_OVERHEAD_DP.dp
        maxOf(cells, header, minWidthDp.dp).coerceAtMost(StationColumn.MAX_WIDTH_DP.dp)
    }
}

private const val CELL_HORIZONTAL_PADDING_DP = 8

/** Padding, sort arrow, filter button and resize handle. */
private const val HEADER_OVERHEAD_DP = 68

internal const val RESIZE_HANDLE_WIDTH_DP = 12

private fun cellStyleFor(column: StationColumn): TextStyle = if (column in MONOSPACE_COLUMNS) {
    CELL_TEXT_STYLE.copy(fontFamily = FontFamily.Monospace)
} else {
    CELL_TEXT_STYLE
}

private val CELL_TEXT_STYLE = TextStyle(fontSize = 12.sp, lineHeight = 15.sp)

private val HEADER_TEXT_STYLE = TextStyle(fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium)

internal val MONOSPACE_COLUMNS: Set<StationColumn> = setOf(
    StationColumn.macAddress,
    StationColumn.firstSeen,
    StationColumn.lastSeen,
    StationColumn.lastRssi,
    StationColumn.bestRssi,
    StationColumn.position,
) + StationColumn.packetTypes
