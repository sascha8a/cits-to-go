package org.opentrafficmap.citstogo.engine

import org.opentrafficmap.citstogo.intersection.ItsExtractionResult
import org.opentrafficmap.citstogo.intersection.ItsFrameExtractor
import org.opentrafficmap.citstogo.intersection.ItsPacket
import org.opentrafficmap.citstogo.protocol.Ieee80211Mac
import org.opentrafficmap.citstogo.station.ItsPacketType
import org.opentrafficmap.citstogo.station.StationObservation

internal data class DecodedObservation(
    val frame: EngineFrame,
    val mac: String?,
    val station: StationObservation,
    val its: ItsPacket?,
    val extraction: ItsExtractionResult,
    val summary: String,
)

internal object ObservationDecoder {
    fun decode(frame: EngineFrame): DecodedObservation {
        val packet = frame.packet
        val extraction = ItsFrameExtractor.extractDetailed(packet.payload)
        val its = (extraction as? ItsExtractionResult.Success)?.packet
        val source = its?.geoNetworkingSource ?: (extraction as? ItsExtractionResult.Beacon)?.source
        val type = its?.messageId?.let(ItsPacketType::fromMessageId)
        val station = StationObservation(
            packetType = type,
            rssiDbm = packet.rssiDbm.takeIf { it != 0 },
            latitudeE7 = source?.latitude, longitudeE7 = source?.longitude,
            stationType = source?.stationType,
            forwardedFrom = source?.takeIf { it.forwarded }?.address,
        )
        val summary = buildList {
            add("#${packet.sequence}")
            type?.let { add(it.label) }
            add("${packet.payload.size} B")
            add(packet.frequencyMhz.takeIf { it > 0 }?.let { "$it MHz" } ?: "— MHz")
            add(packet.rssiDbm.takeIf { it != 0 }?.let { "$it dBm" } ?: "— dBm")
        }.joinToString(" • ")
        return DecodedObservation(frame, Ieee80211Mac.sourceAddress(packet.payload), station, its, extraction, summary)
    }
}
