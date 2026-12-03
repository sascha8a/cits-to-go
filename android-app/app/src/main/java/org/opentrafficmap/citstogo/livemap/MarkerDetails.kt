package org.opentrafficmap.citstogo.livemap

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import org.opentrafficmap.citstogo.station.DiscoveredStation
import org.opentrafficmap.citstogo.protocol.ItsPacketType
import org.opentrafficmap.citstogo.protocol.StationType

/** What the detail card of a tapped marker shows. */
data class MarkerDetails(
    val title: String,
    val rows: List<Pair<String, String>>,
)

object MarkerDetailsFormat {
    fun station(station: StationMarker): MarkerDetails = MarkerDetails(
        title = station.typeLabel,
        rows = listOf(
            "Station ID" to station.stationId.toString(),
            "Speed" to (station.speedMps?.let { "${(it * 3.6).roundToInt()} km/h" } ?: UNAVAILABLE),
            "Heading" to (station.headingDeg?.let { "${it.roundToInt() % 360}°" } ?: UNAVAILABLE),
            "Last seen" to "${duration(station.ageMs)} ago",
        ),
    )

    /** Infrastructure sets a new detection time with every update, so its age reads as the last update. */
    fun denm(denm: DenmMarker, nowMs: Long): MarkerDetails {
        val causeCode = denm.causeCode
        val subCauseCode = denm.subCauseCode
        val rows = mutableListOf<Pair<String, String>>()
        rows += "Cause" to (causeCode?.let { "${DenmCauses.causeLabel(it) ?: "Unknown"} ($it)" } ?: "Unknown")
        if (causeCode != null && subCauseCode != null) {
            val label = DenmCauses.subCauseLabel(causeCode, subCauseCode)
                ?: if (subCauseCode == 0) UNAVAILABLE else "Unknown"
            rows += "Subcause" to "$label ($subCauseCode)"
        }
        denm.informationQuality?.let { rows += "Information quality" to if (it == 0) UNAVAILABLE else "$it of 7" }
        rows += "Sender" to "${denm.stationTypeLabel} ${denm.originatingStationId}"
        rows += if (denm.infrastructure) {
            "Updated" to "${duration(denm.sinceDetectionMs)} ago"
        } else {
            "Detected" to "${duration(denm.sinceDetectionMs)} ago"
        }
        rows += "Last received" to "${duration(denm.sinceReceivedMs)} ago"
        rows += "Expires" to "in ${duration(denm.expiresAtMs - nowMs)}"
        if (denm.eventZone.isNotEmpty()) rows += "Event zone" to "${lengthMeters(denm.eventZone).roundToInt()} m"
        if (denm.traces.isNotEmpty()) rows += "Traces" to denm.traces.size.toString()
        return MarkerDetails(title = denm.label, rows = rows)
    }

    /** Along the line, on a sphere; the points of an event zone lie a few hundred metres apart. */
    private fun lengthMeters(line: List<GeoPosition>): Double = line.zipWithNext { from, to ->
        val latitude = Math.toRadians((from.latitude + to.latitude) / 2)
        val north = Math.toRadians(to.latitude - from.latitude)
        val east = Math.toRadians(to.longitude - from.longitude) * cos(latitude)
        EARTH_RADIUS_M * hypot(north, east)
    }.sum()

    /** A road side unit from history. Times are when the receiver heard it, in a replay when the capture did. */
    fun roadSideUnit(unit: RoadSideUnitMarker, nowMs: Long): MarkerDetails = MarkerDetails(
        title = if (unit.trafficLight) "Traffic light" else "Road side unit",
        rows = heard(
            unit.macAddress,
            unit.firstSeenMs,
            unit.lastSeenMs,
            unit.messageCounts,
            unit.lastRssiDbm,
            unit.bestRssiDbm,
            nowMs,
        ),
    )

    /** A station of the discovery table that the map shows on request, named by its GeoNetworking station type. */
    fun discoveredStation(station: DiscoveredStation, nowMs: Long): MarkerDetails = MarkerDetails(
        title = when {
            station.roadSideUnit && RoadSideUnitHistory.trafficLight(station.typeCounts) -> "Traffic light"
            station.roadSideUnit -> "Road side unit"
            else -> station.geoNetworkingStationType?.let { StationType.label(it) } ?: "Station"
        },
        rows = heard(
            station.macAddress,
            station.firstSeenMs,
            station.lastSeenMs,
            station.typeCounts,
            station.lastRssiDbm,
            station.bestRssiDbm,
            nowMs,
        ),
    )

    private fun heard(
        macAddress: String,
        firstSeenMs: Long,
        lastSeenMs: Long,
        messageCounts: Map<ItsPacketType, Int>,
        lastRssiDbm: Int?,
        bestRssiDbm: Int?,
        nowMs: Long,
    ): List<Pair<String, String>> = listOf(
        "MAC address" to macAddress,
        "Last heard" to ago(lastSeenMs, nowMs),
        "First heard" to ago(firstSeenMs, nowMs),
        "Messages" to ItsPacketType.entries
            .mapNotNull { type -> messageCounts[type]?.let { "${type.label} $it" } }
            .joinToString(", ")
            .ifEmpty { "No ITS messages" },
        "RSSI" to (lastRssiDbm?.let { "$it dBm, best ${bestRssiDbm ?: it} dBm" } ?: UNAVAILABLE),
    )

    /** Whole seconds, minutes from one minute, hours from one hour and days from one day on. */
    fun duration(ms: Long): String {
        val seconds = ms.coerceAtLeast(0L) / 1_000L
        return when {
            seconds < 60 -> "$seconds s"
            seconds < 3_600 -> "${seconds / 60} min ${seconds % 60} s"
            seconds < 86_400 -> "${seconds / 3_600} h ${seconds % 3_600 / 60} min"
            else -> "${seconds / 86_400} d ${seconds % 86_400 / 3_600} h"
        }
    }

    private fun ago(atMs: Long, nowMs: Long): String = if (atMs == 0L) UNAVAILABLE else "${duration(nowMs - atMs)} ago"

    private const val UNAVAILABLE = "Unavailable"
    private const val EARTH_RADIUS_M = 6_371_000.0
}
