package org.opentrafficmap.citstogo.livemap

import java.io.Serializable
import org.opentrafficmap.citstogo.cam.CamDecoder
import org.opentrafficmap.citstogo.cam.CamHighFrequencyContainer
import org.opentrafficmap.citstogo.cam.ReceivedCam
import org.opentrafficmap.citstogo.denm.DeltaPosition
import org.opentrafficmap.citstogo.denm.DenmDecoder
import org.opentrafficmap.citstogo.denm.ReceivedDenm
import org.opentrafficmap.citstogo.protocol.uper.UperDecodeException
import org.opentrafficmap.citstogo.protocol.ItsPacket
import org.opentrafficmap.citstogo.protocol.ItsTime
import org.opentrafficmap.citstogo.protocol.ItsPacketType

/** The latest CAM of a station in transmitted units, received at [receivedAtMs] phone time. */
data class LiveMapStation(
    val stationId: Long,
    val stationType: Int,
    val roadSideUnit: Boolean,
    val latitude: Int,
    val longitude: Int,
    val heading: Int?,
    /** Heading of the latest CAM that had one; a stopped vehicle may omit it. */
    val lastHeading: Int?,
    val speedCms: Int?,
    /** Whether the CAM reports a trailer; false also when it leaves the trailer unknown. */
    val trailer: Boolean,
    val receivedAtMs: Long,
    /** The address the CAM came from, which keys the station table; `null` when unknown. */
    val macAddress: String? = null,
) : Serializable

/**
 * An active DENM event in transmitted units, keyed by its actionId. Times are phone time: [receivedAtMs] is the last
 * reception, repetitions included. The cause is `null` without a decoded SituationContainer.
 */
data class LiveMapDenm(
    val originatingStationId: Long,
    val sequenceNumber: Int,
    val stationType: Int,
    val latitude: Int,
    val longitude: Int,
    val causeCode: Int?,
    val subCauseCode: Int?,
    val informationQuality: Int?,
    val detectedAtMs: Long,
    val receivedAtMs: Long,
    val expiresAtMs: Long,
    /** The event zone from the event position on, `null` without at least one known point. */
    val eventZone: PositionLine? = null,
    /** The traces from the event position on that have at least one known point. */
    val traces: List<PositionLine> = emptyList(),
) : Serializable

/** Latitude/longitude pairs in 0.1 microdegrees, packed into one array. */
class PositionLine(private val coordinates: IntArray) : Serializable {
    val size: Int get() = coordinates.size / 2

    fun latitude(index: Int): Int = coordinates[2 * index]

    fun longitude(index: Int): Int = coordinates[2 * index + 1]

    override fun equals(other: Any?): Boolean = other is PositionLine && coordinates.contentEquals(other.coordinates)

    override fun hashCode(): Int = coordinates.contentHashCode()

    override fun toString(): String = "PositionLine(${coordinates.toList().chunked(2)})"

    companion object {
        /**
         * The line from [latitude], [longitude] along [offsets], each from the position before; `null` if it has no
         * second position. It ends in front of an unavailable offset, after which no position is known.
         */
        fun of(latitude: Int, longitude: Int, offsets: List<DeltaPosition>): PositionLine? {
            val known = offsets.takeWhile {
                it.latitude != DeltaPosition.UNAVAILABLE && it.longitude != DeltaPosition.UNAVAILABLE
            }
            if (known.isEmpty()) return null
            val coordinates = IntArray(2 * (known.size + 1))
            coordinates[0] = latitude
            coordinates[1] = longitude
            known.forEachIndexed { index, offset ->
                coordinates[2 * index + 2] = coordinates[2 * index] + offset.latitude
                coordinates[2 * index + 3] = coordinates[2 * index + 1] + offset.longitude
            }
            return PositionLine(coordinates)
        }
    }
}

data class LiveMapSnapshot(
    val stations: List<LiveMapStation>,
    val denms: List<LiveMapDenm>,
    /**
     * When each road side unit was last heard in this capture or replay, in phone time and keyed by the address of
     * the station table. Unlike the table it is right during a replay of an old recording.
     */
    val roadSideUnitsHeardAtMs: Map<String, Long> = emptyMap(),
) : Serializable

/**
 * Stations and DENM events for the map. Times are phone time; in a replay, DENM detection and expiry
 * are shifted by the frame's capture time.
 */
class LiveMapStore {
    // In the order of their latest CAM.
    private val stations = LinkedHashMap<Long, StationEntry>()
    private val denms = HashMap<ActionId, DenmEntry>()
    // In the order they were last heard.
    private val roadSideUnitsHeard = LinkedHashMap<String, Long>()

    /**
     * Adds a CAM or DENM; other and malformed messages are ignored. [capturedAtMs] is the capture time of the frame
     * in a replay and [receivedAtMs] when live.
     */
    @Synchronized
    fun accept(packet: ItsPacket, receivedAtMs: Long, capturedAtMs: Long, macAddress: String? = null) {
        try {
            when (packet.messageId) {
                ItsPacketType.CAM.messageId -> CamDecoder.decode(packet)?.let { accept(it, receivedAtMs, macAddress) }
                ItsPacketType.DENM.messageId ->
                    DenmDecoder.decode(packet)?.let { accept(it, receivedAtMs, capturedAtMs) }
            }
        } catch (_: UperDecodeException) {
            // A malformed message is dropped on its own.
        }
    }

    @Synchronized
    internal fun accept(cam: ReceivedCam, receivedAtMs: Long, macAddress: String? = null) {
        val stored = stations[cam.stationId]
        if (stored != null && !stored.isOlderThan(cam, receivedAtMs)) return
        stations.remove(cam.stationId)
        if (stations.size >= MAX_STATIONS) stations.remove(stations.keys.first())
        stations[cam.stationId] =
            StationEntry(cam, receivedAtMs, lastHeading = cam.heading ?: stored?.lastHeading, macAddress = macAddress)
    }

    /** Notes that the road side unit at [macAddress] sent any message at [receivedAtMs]. */
    @Synchronized
    fun heardRoadSideUnit(macAddress: String, receivedAtMs: Long) {
        roadSideUnitsHeard.remove(macAddress)
        if (roadSideUnitsHeard.size >= MAX_ROAD_SIDE_UNITS_HEARD) roadSideUnitsHeard.remove(roadSideUnitsHeard.keys.first())
        roadSideUnitsHeard[macAddress] = receivedAtMs
    }

    /** Applies the receiving rules of EN 302 637-3 V1.3.1 §8.4.2, which TS 103 831 keeps. */
    @Synchronized
    internal fun accept(denm: ReceivedDenm, receivedAtMs: Long, capturedAtMs: Long) {
        val detectedAtMs = ItsTime.toUnixMs(denm.detectionTimeIts) + receivedAtMs - capturedAtMs
        val expiresAtMs = detectedAtMs + denm.validityDurationSeconds * 1_000L
        if (expiresAtMs <= receivedAtMs) return
        val actionId = ActionId(denm.originatingStationId, denm.sequenceNumber)
        val stored = denms[actionId]?.takeIf { it.expiresAtMs > receivedAtMs }
        if (stored == null) {
            // A termination of an unknown event is discarded.
            if (denm.termination != null) return
        } else {
            val previous = stored.denm
            if (
                denm.referenceTimeIts < previous.referenceTimeIts ||
                denm.detectionTimeIts < previous.detectionTimeIts
            ) {
                return
            }
            if (
                denm.referenceTimeIts == previous.referenceTimeIts &&
                denm.detectionTimeIts == previous.detectionTimeIts &&
                denm.termination == previous.termination
            ) {
                stored.receivedAtMs = receivedAtMs
                return
            }
        }
        if (actionId !in denms && denms.size >= MAX_DENMS) denms.remove(denms.minBy { it.value.expiresAtMs }.key)
        // A termination hides the event but stays until both have expired, so that late repetitions of the
        // terminated DENM are outdated instead of new.
        val keptUntilMs = if (denm.termination != null && stored != null) {
            maxOf(expiresAtMs, stored.expiresAtMs)
        } else {
            expiresAtMs
        }
        denms[actionId] = DenmEntry(denm, detectedAtMs, keptUntilMs, receivedAtMs)
    }

    /**
     * Forgets all stations and DENM events. The ordering rules compare with what is stored, so each capture and each
     * replay starts empty.
     */
    @Synchronized
    fun clear() {
        stations.clear()
        denms.clear()
        roadSideUnitsHeard.clear()
    }

    /**
     * Drops stations after the longest time the map keeps them and expired DENMs, and returns what remains to be shown. The
     * event zones and traces share [MAX_LINE_POSITIONS]; should they not all fit, those of the events received last
     * come first.
     */
    @Synchronized
    fun snapshot(nowMs: Long): LiveMapSnapshot {
        stations.values.removeAll { nowMs - it.receivedAtMs > LiveMapModel.MAX_STATION_RETENTION_MS }
        denms.values.removeAll { it.expiresAtMs <= nowMs }
        var linePositionsLeft = MAX_LINE_POSITIONS
        return LiveMapSnapshot(
            stations = stations.values.map { it.snapshot() },
            denms = denms.values.sortedByDescending { it.receivedAtMs }.mapNotNull { entry ->
                entry.snapshot(linePositionsLeft)?.also { denm ->
                    linePositionsLeft -= (denm.eventZone?.size ?: 0) + denm.traces.sumOf { it.size }
                }
            },
            roadSideUnitsHeardAtMs = LinkedHashMap(roadSideUnitsHeard),
        )
    }

    private class StationEntry(
        val cam: ReceivedCam,
        val receivedAtMs: Long,
        val lastHeading: Int?,
        val macAddress: String?,
    ) {
        /**
         * Whether [newer] follows this CAM. The generationDeltaTime wraps every 65.536 s, so it orders CAMs only
         * within half that range; after a longer gap any CAM is newer.
         */
        fun isOlderThan(newer: ReceivedCam, newerReceivedAtMs: Long): Boolean {
            val advance = (newer.generationDeltaTime - cam.generationDeltaTime).mod(GENERATION_DELTA_TIME_RANGE)
            return advance in 1 until GENERATION_DELTA_TIME_RANGE / 2 ||
                newerReceivedAtMs - receivedAtMs >= CAM_REORDERING_WINDOW_MS
        }

        fun snapshot() = LiveMapStation(
            stationId = cam.stationId,
            stationType = cam.stationType,
            roadSideUnit = cam.highFrequencyContainer == CamHighFrequencyContainer.RoadSideUnit,
            latitude = cam.latitude,
            longitude = cam.longitude,
            heading = cam.heading,
            lastHeading = lastHeading,
            speedCms = cam.speedCms,
            trailer = cam.trailer == true,
            receivedAtMs = receivedAtMs,
            macAddress = macAddress,
        )
    }

    private class DenmEntry(
        val denm: ReceivedDenm,
        val detectedAtMs: Long,
        val expiresAtMs: Long,
        var receivedAtMs: Long,
    ) {
        private val eventZone = denm.situation?.eventZone?.let { line(it) }
        private val traces = denm.traces.mapNotNull { line(it) }

        /**
         * `null` once terminated or without an event position. The event zone and traces come along as far as they
         * fit into [linePositions].
         */
        fun snapshot(linePositions: Int): LiveMapDenm? {
            if (denm.termination != null) return null
            val latitude = denm.latitude ?: return null
            val longitude = denm.longitude ?: return null
            var left = linePositions
            fun fits(line: PositionLine): Boolean = (line.size <= left).also { if (it) left -= line.size }
            return LiveMapDenm(
                originatingStationId = denm.originatingStationId,
                sequenceNumber = denm.sequenceNumber,
                stationType = denm.stationType,
                latitude = latitude,
                longitude = longitude,
                causeCode = denm.situation?.causeCode,
                subCauseCode = denm.situation?.subCauseCode,
                informationQuality = denm.situation?.informationQuality,
                detectedAtMs = detectedAtMs,
                receivedAtMs = receivedAtMs,
                expiresAtMs = expiresAtMs,
                eventZone = eventZone?.takeIf(::fits),
                traces = traces.filter(::fits),
            )
        }

        private fun line(offsets: List<DeltaPosition>): PositionLine? {
            return PositionLine.of(denm.latitude ?: return null, denm.longitude ?: return null, offsets)
        }
    }

    private data class ActionId(val originatingStationId: Long, val sequenceNumber: Int)

    private companion object {
        const val MAX_STATIONS = 500
        const val MAX_DENMS = 200
        const val MAX_ROAD_SIDE_UNITS_HEARD = 1_024

        /** Shared budget for event zones and traces; about 100 DENMs with one 41-point trace each. */
        const val MAX_LINE_POSITIONS = 4_000
        const val GENERATION_DELTA_TIME_RANGE = 65_536
        const val CAM_REORDERING_WINDOW_MS = 30_000L
    }
}
