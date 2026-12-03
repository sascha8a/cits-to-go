package org.opentrafficmap.citstogo.station

import java.io.Serializable
import org.opentrafficmap.citstogo.protocol.ItsPacketType

/** Aggregated observations of one station, keyed by MAC address. Timestamps are epoch ms; 0 means never seen. */
data class DiscoveredStation(
    val macAddress: String,
    val firstSeenMs: Long = 0L,
    val lastSeenMs: Long = 0L,
    val typeCounts: Map<ItsPacketType, Int> = emptyMap(),
    val lastRssiDbm: Int? = null,
    val bestRssiDbm: Int? = null,
    val latitudeE7: Int? = null,
    val longitudeE7: Int? = null,
    val positionTimeMs: Long = 0L,
    /** Station type from the GeoNetworking address. */
    val geoNetworkingStationType: Int? = null,
) : Serializable {
    val roadSideUnit: Boolean get() = geoNetworkingStationType == ROAD_SIDE_UNIT_STATION_TYPE

    companion object {
        const val ROAD_SIDE_UNIT_STATION_TYPE = 15
    }
}

data class StationObservation(
    val packetType: ItsPacketType? = null,
    val rssiDbm: Int? = null,
    val latitudeE7: Int? = null,
    val longitudeE7: Int? = null,
    /** Station type from the GeoNetworking address. */
    val stationType: Int? = null,
    /** Originating station's MAC when the packet was forwarded; position and type then belong to it. */
    val forwardedFrom: String? = null,
)
