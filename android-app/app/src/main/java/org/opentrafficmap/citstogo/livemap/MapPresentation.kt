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

        /**
         * Road side units heard within [historyDays], all for 0, and the live map. A road side unit that also sends
         * CAMs shows once, as a road side unit. While [receiving], what was not heard within [staleAfterMs] is stale.
         */
        fun build(
            snapshot: LiveMapSnapshot?,
            knownRoadSideUnits: List<DiscoveredStation>,
            staleAfterMs: Long,
            historyDays: Int,
            receiving: Boolean,
            nowMs: Long,
        ): MapPresentation {
            val staleMs = LiveMapModel.staleAfterMs(staleAfterMs)
            val roadSideUnits = RoadSideUnitHistory.build(
                knownRoadSideUnits, nowMs, historyDays,
                heardAtMs = snapshot?.roadSideUnitsHeardAtMs.orEmpty(),
                staleAfterMs = staleMs.takeIf { receiving },
            )
            val shown = roadSideUnits.mapTo(HashSet()) { it.macAddress }
            val liveMap = snapshot?.let { live ->
                val stations = live.stations.filterNot { it.roadSideUnit && it.macAddress in shown }
                LiveMapModel.build(live.copy(stations = stations), nowMs, staleMs, receiving)
            } ?: Empty.liveMap
            return MapPresentation(liveMap, roadSideUnits, nowMs)
        }
    }
}
