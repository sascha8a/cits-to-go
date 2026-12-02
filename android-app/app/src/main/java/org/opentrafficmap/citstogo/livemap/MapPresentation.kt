package org.opentrafficmap.citstogo.livemap

import org.opentrafficmap.citstogo.station.DiscoveredStation

/** A marker's stable identity, independent of the renderer's feature format. */
sealed interface MarkerRef {
    data class Station(val stationId: Long) : MarkerRef
    data class Denm(val id: String) : MarkerRef
    data class RoadSideUnit(val macAddress: String) : MarkerRef
    data class Focus(val macAddress: String) : MarkerRef
}

/** A history marker can represent the focused station without drawing a second pin. */
internal data class MapFocus(val target: FocusMarker, val pin: FocusMarker?)

internal data class MapPresentation(
    val liveMap: LiveMap,
    val roadSideUnits: List<RoadSideUnitMarker>,
    private val nowMs: Long,
) {
    fun focus(station: DiscoveredStation?): MapFocus? {
        val target = station?.let(FocusMarker::of) ?: return null
        val pin = target.takeUnless { marker -> roadSideUnits.any { it.macAddress == marker.macAddress } }
        return MapFocus(target, pin)
    }

    fun details(marker: MarkerRef?, focusedStation: DiscoveredStation?): MarkerDetails? = when (marker) {
        is MarkerRef.Station -> liveMap.stations.firstOrNull { it.stationId == marker.stationId }
            ?.let(MarkerDetailsFormat::station)
        is MarkerRef.Denm -> liveMap.denms.firstOrNull { it.id == marker.id }
            ?.let { MarkerDetailsFormat.denm(it, nowMs) }
        is MarkerRef.RoadSideUnit -> roadSideUnits.firstOrNull { it.macAddress == marker.macAddress }
            ?.let { MarkerDetailsFormat.roadSideUnit(it, nowMs) }
        is MarkerRef.Focus -> focusedStation?.takeIf { it.macAddress == marker.macAddress }
            ?.let { MarkerDetailsFormat.discoveredStation(it, nowMs) }
        null -> null
    }

    companion object {
        val Empty = MapPresentation(LiveMap(emptyList(), emptyList()), emptyList(), 0)

        fun build(
            snapshot: LiveMapSnapshot?,
            knownRoadSideUnits: List<DiscoveredStation>,
            stationTimeoutMs: Long,
            showHistory: Boolean,
            historyDays: Int,
            nowMs: Long,
        ) = MapPresentation(
            liveMap = snapshot?.let { LiveMapModel.build(it, nowMs, stationTimeoutMs) } ?: Empty.liveMap,
            roadSideUnits = if (showHistory) RoadSideUnitHistory.build(knownRoadSideUnits, nowMs, historyDays) else emptyList(),
            nowMs = nowMs,
        )
    }
}
