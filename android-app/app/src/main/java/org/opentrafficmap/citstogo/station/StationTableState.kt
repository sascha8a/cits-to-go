package org.opentrafficmap.citstogo.station

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject
import org.opentrafficmap.citstogo.protocol.ItsPacketType

enum class StationColumnKind {
    Text,
    Count,
    Signal,
    Timestamp,
    Position,
    ;

    val sortsDescendingFirst: Boolean get() = this != Text
}

/** A column of the discovered-stations table: preference key, rendering, sorting and filtering. */
class StationColumn(
    val key: String,
    val title: String,
    val minWidthDp: Int,
    val kind: StationColumnKind,
    val packetType: ItsPacketType? = null,
    val number: (DiscoveredStation) -> Double? = { null },
    /** Cell text; text filters match against this. */
    val display: (DiscoveredStation) -> String = { MISSING },
) {
    val filterable: Boolean get() = kind != StationColumnKind.Position

    override fun toString(): String = key

    companion object {
        const val MISSING = "—"

        const val MAX_WIDTH_DP = 320

        val macAddress = StationColumn(
            key = "mac_address",
            title = "MAC Address",
            minWidthDp = 148,
            kind = StationColumnKind.Text,
            display = { it.macAddress },
        )

        val lastSeen = StationColumn(
            key = "last_seen",
            title = "Last Seen",
            minWidthDp = 132,
            kind = StationColumnKind.Timestamp,
            number = { it.lastSeenMs.takeIf { seen -> seen > 0L }?.toDouble() },
            display = { station -> StationTime.stamp(station.lastSeenMs) },
        )

        val firstSeen = StationColumn(
            key = "first_seen",
            title = "First Seen",
            minWidthDp = 132,
            kind = StationColumnKind.Timestamp,
            number = { it.firstSeenMs.takeIf { seen -> seen > 0L }?.toDouble() },
            display = { station -> StationTime.stamp(station.firstSeenMs) },
        )

        /** From the GeoNetworking source position vector, not from ITS payload containers. */
        val position = StationColumn(
            key = "position",
            title = "GeoNetworking Position",
            minWidthDp = 156,
            kind = StationColumnKind.Position,
            number = { station -> station.positionTimeMs.takeIf { it > 0L }?.toDouble() },
            display = { station ->
                val latitude = station.latitudeE7
                val longitude = station.longitudeE7
                if (latitude == null || longitude == null) {
                    MISSING
                } else {
                    String.format(
                        Locale.US,
                        "%.5f, %.5f",
                        latitude / 10_000_000.0,
                        longitude / 10_000_000.0,
                    )
                }
            },
        )

        val lastRssi = StationColumn(
            key = "last_rssi",
            title = "Last RSSI",
            minWidthDp = 96,
            kind = StationColumnKind.Signal,
            number = { it.lastRssiDbm?.toDouble() },
            display = { station -> station.lastRssiDbm?.let { "$it dBm" } ?: MISSING },
        )

        val bestRssi = StationColumn(
            key = "best_rssi",
            title = "Best RSSI",
            minWidthDp = 96,
            kind = StationColumnKind.Signal,
            number = { it.bestRssiDbm?.toDouble() },
            display = { station -> station.bestRssiDbm?.let { "$it dBm" } ?: MISSING },
        )

        val packetTypes: List<StationColumn> = ItsPacketType.entries.map { type ->
            StationColumn(
                key = "type_${type.name.lowercase(Locale.US)}",
                title = type.label,
                minWidthDp = 76,
                kind = StationColumnKind.Count,
                packetType = type,
                number = { station -> (station.typeCounts[type] ?: 0).toDouble() },
                display = { station -> (station.typeCounts[type] ?: 0).toString() },
            )
        }

        val ordered: List<StationColumn> =
            listOf(macAddress, lastSeen, firstSeen, position) + packetTypes + listOf(lastRssi, bestRssi)

        val default: StationColumn get() = lastSeen

        fun fromKey(key: String?): StationColumn? = ordered.firstOrNull { it.key == key }
    }
}

object StationTime {
    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss")
    private val clockAndDay = DateTimeFormatter.ofPattern("dd.MM HH:mm:ss")
    private val zone: ZoneId get() = ZoneId.systemDefault()

    /** Clock time for today, date and time otherwise. */
    fun stamp(instantMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (instantMs <= 0L) return StationColumn.MISSING
        val moment = Instant.ofEpochMilli(instantMs).atZone(zone)
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate() == moment.toLocalDate()
        return (if (today) clock else clockAndDay).format(moment)
    }

    /** Coarse "how long ago" caption, e.g. `just now`, `42 s`, `3 min`, `2 h`, `5 d`. */
    fun ago(instantMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (instantMs <= 0L) return StationColumn.MISSING
        val seconds = ((nowMs - instantMs) / 1_000L).coerceAtLeast(0L)
        return when {
            seconds < 5 -> "just now"
            seconds < 60 -> "${seconds}s"
            seconds < 3_600 -> "${seconds / 60} min"
            seconds < 86_400 -> "${seconds / 3_600} h"
            else -> "${seconds / 86_400} d"
        }
    }
}

/** Persisted sorting, filters and column widths of the discovery table. */
data class StationTableState(
    val sortColumn: StationColumn = StationColumn.default,
    val sortDescending: Boolean = StationColumn.default.kind.sortsDescendingFirst,
    val filters: Map<StationColumn, StationFilter> = emptyMap(),
    /** User-resized column widths in dp; other columns are measured. */
    val widths: Map<StationColumn, Int> = emptyMap(),
) {
    /** Sorts by [column], or reverses if it is already the sort column. */
    fun sortedBy(column: StationColumn): StationTableState = when {
        column != sortColumn -> StationTableState(column, column.kind.sortsDescendingFirst, filters, widths)
        else -> copy(sortDescending = !sortDescending)
    }

    fun widthOf(column: StationColumn): Int? = widths[column]

    fun withWidth(column: StationColumn, widthDp: Int): StationTableState =
        copy(widths = widths + (column to widthDp.coerceIn(column.minWidthDp, StationColumn.MAX_WIDTH_DP)))

    fun withoutWidth(column: StationColumn): StationTableState =
        if (!widths.containsKey(column)) this else copy(widths = widths - column)

    /** A null or blank filter removes the column's filter. */
    fun withFilter(column: StationColumn, filter: StationFilter?): StationTableState {
        val next = filters.toMutableMap()
        if (filter == null || filter.isBlank || !column.filterable) {
            next.remove(column)
        } else {
            next[column] = filter
        }
        return copy(filters = next)
    }

    fun withoutFilter(column: StationColumn): StationTableState =
        if (!filters.containsKey(column)) this else copy(filters = filters - column)

    fun resetView(): StationTableState = DEFAULT

    /** Filtered and sorted rows. [nowMs] resolves rolling time filters. */
    fun rows(stations: List<DiscoveredStation>, nowMs: Long = System.currentTimeMillis()): List<DiscoveredStation> {
        val matching = if (filters.isEmpty()) stations else stations.filter { station ->
            filters.all { (column, filter) -> filter.matches(column, station, nowMs) }
        }
        val sign = if (sortDescending) -1 else 1
        return matching.sortedWith { first, second ->
            val left = sortColumn.number(first)
            val right = sortColumn.number(second)
            val order = when {
                // Rows without a value in the sorted column stay at the bottom either way.
                left == null && right == null ->
                    sortColumn.display(first).compareTo(sortColumn.display(second), ignoreCase = true) * sign
                left == null -> 1
                right == null -> -1
                else -> left.compareTo(right) * sign
            }
            order.takeIf { it != 0 } ?: first.macAddress.compareTo(second.macAddress)
        }
    }

    fun encode(): String = JSONObject()
        .put(KEY_SORT, sortColumn.key)
        .put(KEY_DESCENDING, sortDescending)
        .put(KEY_FILTERS, JSONObject().apply {
            filters.forEach { (column, filter) -> put(column.key, JSONObject().also(filter::encode)) }
        })
        .put(KEY_WIDTHS, JSONObject().apply {
            widths.forEach { (column, width) -> put(column.key, width) }
        })
        .toString()

    companion object {
        val DEFAULT = StationTableState()

        fun decode(raw: String?): StationTableState {
            if (raw.isNullOrBlank()) return DEFAULT
            val json = runCatching { JSONObject(raw) }.getOrNull() ?: return DEFAULT
            // Drop the direction too if the stored column no longer exists.
            val storedSortColumn = StationColumn.fromKey(json.optString(KEY_SORT).takeIf { it.isNotEmpty() })
            val sortColumn = storedSortColumn ?: StationColumn.default
            val filters = storedFilters(json.optJSONObject(KEY_FILTERS))
            val widths = storedColumns(json.optJSONObject(KEY_WIDTHS)) { column, raw ->
                raw.toIntOrNull()?.coerceIn(column.minWidthDp, StationColumn.MAX_WIDTH_DP)
            }
            val descending = if (storedSortColumn != null && json.has(KEY_DESCENDING)) {
                json.getBoolean(KEY_DESCENDING)
            } else {
                sortColumn.kind.sortsDescendingFirst
            }
            return StationTableState(
                sortColumn = sortColumn,
                sortDescending = descending,
                filters = filters,
                widths = widths,
            )
        }

        /** Accepts JSON filters and legacy free-text queries; drops unknown or unusable entries. */
        private fun storedFilters(stored: JSONObject?): Map<StationColumn, StationFilter> {
            if (stored == null) return emptyMap()
            return buildMap {
                val keys = stored.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val column = StationColumn.fromKey(key) ?: continue
                    val filter = when (val raw = stored.opt(key)) {
                        is JSONObject -> StationFilter.decode(column, raw)
                        is String -> StationFilter.fromLegacyQuery(column, raw)
                        else -> null
                    } ?: continue
                    put(column, filter)
                }
            }
        }

        private fun <T : Any> storedColumns(
            stored: JSONObject?,
            parse: (StationColumn, String) -> T?,
        ): Map<StationColumn, T> {
            if (stored == null) return emptyMap()
            return buildMap {
                val keys = stored.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val column = StationColumn.fromKey(key) ?: continue
                    val value = parse(column, stored.optString(key)) ?: continue
                    put(column, value)
                }
            }
        }

        private const val KEY_SORT = "sort"
        private const val KEY_DESCENDING = "descending"
        private const val KEY_FILTERS = "filters"
        private const val KEY_WIDTHS = "widths"
    }
}
