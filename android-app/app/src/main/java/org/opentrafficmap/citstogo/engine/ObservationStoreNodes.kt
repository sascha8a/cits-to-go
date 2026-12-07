package org.opentrafficmap.citstogo.engine

import org.opentrafficmap.citstogo.data.StationSnapshot
import org.opentrafficmap.citstogo.station.DiscoveredStation
import org.opentrafficmap.citstogo.station.StationDiscoveryStore
import org.opentrafficmap.citstogo.livemap.LiveMapStore
import org.opentrafficmap.citstogo.intersection.IntersectionStateStore

/** Feature stores fed with typed observations. All calls happen on the coordinator thread. */
internal class StationStoreNode(private val store: StationDiscoveryStore = StationDiscoveryStore()) {
    val generation get() = store.generation
    fun accept(observation: DecodedObservation) {
        val mac = observation.mac ?: return
        store.observe(mac, observation.station,
            observation.frame.packet.wallClockMs ?: observation.frame.observedAtMs)
    }
    fun snapshot() = StationSnapshot(store.snapshot(), store.roadSideUnits())
    fun persistenceSnapshot() = store.persistenceSnapshot()
    fun clear(keepRoadSideUnits: Boolean) = store.clear(keepRoadSideUnits)
}

internal class MapStoreNode(private val store: LiveMapStore = LiveMapStore()) {
    fun accept(observation: DecodedObservation) {
        val received = observation.frame.observedAtMs
        // The station table keys a forwarded packet's position and type by its originator, so the map does too.
        val address = observation.station.forwardedFrom ?: observation.mac
        if (address != null && observation.station.stationType == DiscoveredStation.ROAD_SIDE_UNIT_STATION_TYPE) {
            store.heardRoadSideUnit(address, received)
        }
        val packet = observation.its ?: return
        store.accept(packet, received, observation.frame.packet.wallClockMs ?: received, address)
    }
    fun snapshot(nowMs: Long) = store.snapshot(nowMs)
    fun clear() = store.clear()
}

internal class IntersectionStoreNode(private val store: IntersectionStateStore = IntersectionStateStore()) {
    fun accept(observation: DecodedObservation) = store.accept(observation.extraction, observation.frame.observedAtMs)
    fun snapshot(nowMs: Long, maxAgeMs: Long) = store.activeSnapshots(nowMs, maxAgeMs)
    fun diagnostics() = store.diagnostics()
}
