package org.opentrafficmap.citstogo.engine

import org.opentrafficmap.citstogo.data.StationSnapshot
import org.opentrafficmap.citstogo.station.StationDiscoveryStore
import org.opentrafficmap.citstogo.livemap.LiveMapStore
import org.opentrafficmap.citstogo.intersection.IntersectionStateStore

/** Feature nodes receive one typed observation, not the radio's byte stream. The coordinator
 * serializes their updates and snapshot reads; none depends on the Activity or on another store. */
internal class StationStoreNode(private val store: StationDiscoveryStore = StationDiscoveryStore()) {
    val generation get() = store.generation
    fun accept(observation: DecodedObservation) {
        val mac = observation.mac ?: return
        store.observe(mac, observation.station,
            observation.frame.packet.wallClockMs ?: observation.frame.observedAtMs)
    }
    fun snapshot() = StationSnapshot(store.snapshot(), store.roadSideUnits())
    fun restore(json: String?) = store.restore(json)
    fun seedMacAddresses(addresses: Collection<String>) = store.seedMacAddresses(addresses)
    fun encode() = store.encode()
    fun clear(keepRoadSideUnits: Boolean) = store.clear(keepRoadSideUnits)
}

internal class MapStoreNode(private val store: LiveMapStore = LiveMapStore()) {
    fun accept(observation: DecodedObservation) {
        val packet = observation.its ?: return
        val received = observation.frame.observedAtMs
        store.accept(packet, received, observation.frame.packet.wallClockMs ?: received)
    }
    fun snapshot(nowMs: Long) = store.snapshot(nowMs)
    fun clear() = store.clear()
}

internal class IntersectionStoreNode(private val store: IntersectionStateStore = IntersectionStateStore()) {
    fun accept(observation: DecodedObservation) = store.accept(observation.extraction, observation.frame.observedAtMs)
    fun snapshot(nowMs: Long, maxAgeMs: Long) = store.activeSnapshots(nowMs, maxAgeMs)
    fun diagnostics() = store.diagnostics()
}
