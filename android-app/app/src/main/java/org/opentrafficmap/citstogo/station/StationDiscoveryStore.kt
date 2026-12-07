package org.opentrafficmap.citstogo.station

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong
import org.opentrafficmap.citstogo.protocol.ItsPacketType

/**
 * Per-station aggregates keyed by MAC address. RSUs have their own capacity so passing traffic does
 * not evict them; within each kind the longest-unseen record is evicted first. Thread-safe.
 */
class StationDiscoveryStore(
    private val maxStations: Int = MAX_STATIONS,
    private val maxRoadSideUnits: Int = MAX_ROAD_SIDE_UNITS,
) {
    private val records = LinkedHashMap<String, Record>()

    private val generationCounter = AtomicLong()

    /** Incremented on every change. */
    val generation: Long get() = generationCounter.get()

    val stationCount: Int get() = synchronized(this) { records.size }

    /**
     * Folds one packet into [macAddress]'s record. For forwarded packets, position and station type go
     * to the originating station; counts and RSSI stay with the sender.
     */
    fun observe(macAddress: String, observation: StationObservation, seenAtMs: Long) {
        synchronized(this) {
            val record = records.getOrPut(macAddress) { Record(macAddress) }
            observation.packetType?.let { type ->
                record.typeCounts[type] = (record.typeCounts[type] ?: 0) + 1
            }
            observation.rssiDbm?.let { rssi ->
                record.lastRssiDbm = rssi
                record.bestRssiDbm = maxOf(record.bestRssiDbm ?: rssi, rssi)
            }
            record.seen(seenAtMs)
            val source = when (val forwardedFrom = observation.forwardedFrom) {
                null, macAddress -> record
                else -> forwardedFrom.takeIf(::isUnicastAddress)?.let { address ->
                    records.getOrPut(address) { Record(address) }.also { it.seen(seenAtMs) }
                }
            }
            if (source != null) observation.stationType?.let { source.geoNetworkingStationType = it }
            val latitude = observation.latitudeE7
            val longitude = observation.longitudeE7
            if (source != null && latitude != null && longitude != null && isUsablePosition(latitude, longitude)) {
                source.latitudeE7 = latitude
                source.longitudeE7 = longitude
                source.positionTimeMs = seenAtMs
            }
            generationCounter.incrementAndGet()
            evictLeastRecentlySeen()
        }
    }

    /** Adds address-only records so every address counted on the home screen has a row. */
    fun seedMacAddresses(macAddresses: Collection<String>) {
        synchronized(this) {
            val missing = macAddresses.filter { it.isNotBlank() && !records.containsKey(it) }
            if (missing.isEmpty()) return
            missing.forEach { records[it] = Record(it) }
            generationCounter.incrementAndGet()
            evictLeastRecentlySeen()
        }
    }

    /** Snapshot of every record, newest activity first. */
    fun snapshot(limit: Int = Int.MAX_VALUE): List<DiscoveredStation> = synchronized(this) {
        records.values.sortedByDescending { it.lastSeenMs }.take(maxOf(limit, 0)).map { it.toStation() }
    }

    fun clear(keepRoadSideUnits: Boolean = false) {
        synchronized(this) {
            val removed = if (keepRoadSideUnits) {
                records.values.removeAll { !it.roadSideUnit }
            } else {
                records.isNotEmpty().also { records.clear() }
            }
            if (!removed) return
            generationCounter.incrementAndGet()
        }
    }

    /** The road side units with a position, newest activity first. */
    fun roadSideUnits(): List<DiscoveredStation> = synchronized(this) {
        records.values
            .filter { it.roadSideUnit && it.latitudeE7 != null && it.longitudeE7 != null }
            .sortedByDescending { it.lastSeenMs }
            .map { it.toStation() }
    }

    /** Detached, unsorted copy for the persistence worker. */
    internal fun persistenceSnapshot(): List<DiscoveredStation> = synchronized(this) {
        records.values.map { it.toStation() }
    }

    fun encode(): String = encode(persistenceSnapshot())

    /** Loads [encode]d records; existing in-memory records win, malformed entries are skipped. */
    fun restore(json: String?) {
        if (json.isNullOrBlank()) return
        synchronized(this) {
            val stations = runCatching { JSONObject(json).getJSONArray(KEY_STATIONS) }.getOrNull() ?: return
            var restored = 0
            for (index in 0 until stations.length()) {
                val record = runCatching { Record.fromJson(stations.getJSONObject(index)) }.getOrNull() ?: continue
                if (records.containsKey(record.macAddress)) continue
                records[record.macAddress] = record
                restored += 1
            }
            if (restored == 0) return
            generationCounter.incrementAndGet()
            evictLeastRecentlySeen()
        }
    }

    private fun evictLeastRecentlySeen() {
        if (records.size <= minOf(maxStations, maxRoadSideUnits)) return
        evictLeastRecentlySeen(roadSideUnits = false, limit = maxStations)
        evictLeastRecentlySeen(roadSideUnits = true, limit = maxRoadSideUnits)
    }

    private fun evictLeastRecentlySeen(roadSideUnits: Boolean, limit: Int) {
        val excess = records.values.count { it.roadSideUnit == roadSideUnits } - limit
        if (excess <= 0) return
        records.values
            .filter { it.roadSideUnit == roadSideUnits }
            .sortedBy { it.lastSeenMs }
            .take(excess)
            .forEach { records.remove(it.macAddress) }
    }

    /** Rejects zeroed positions and the ITS "unavailable" sentinels. */
    private fun isUsablePosition(latitudeE7: Int, longitudeE7: Int): Boolean =
        (latitudeE7 != 0 || longitudeE7 != 0) &&
            latitudeE7 > MIN_LATITUDE_E7 && latitudeE7 < MAX_LATITUDE_E7 &&
            longitudeE7 > MIN_LONGITUDE_E7 && longitudeE7 < MAX_LONGITUDE_E7

    private fun isUnicastAddress(address: String): Boolean {
        val octets = address.split(':').map { it.toIntOrNull(16) ?: return false }
        return octets.size == MAC_ADDRESS_LEN && octets.all { it in 0..0xff } && octets.any { it != 0 } &&
            octets[0] and 0x01 == 0
    }

    private class Record(val macAddress: String) {
        val typeCounts = LinkedHashMap<ItsPacketType, Int>()
        var firstSeenMs: Long = 0L
        var lastSeenMs: Long = 0L
        var lastRssiDbm: Int? = null
        var bestRssiDbm: Int? = null
        var latitudeE7: Int? = null
        var longitudeE7: Int? = null
        var positionTimeMs: Long = 0L
        var geoNetworkingStationType: Int? = null

        val roadSideUnit: Boolean
            get() = geoNetworkingStationType == DiscoveredStation.ROAD_SIDE_UNIT_STATION_TYPE

        fun seen(atMs: Long) {
            firstSeenMs = if (firstSeenMs == 0L) atMs else minOf(firstSeenMs, atMs)
            lastSeenMs = maxOf(lastSeenMs, atMs)
        }

        fun toStation(): DiscoveredStation = DiscoveredStation(
            macAddress = macAddress,
            firstSeenMs = firstSeenMs,
            lastSeenMs = lastSeenMs,
            typeCounts = typeCounts.toMap(),
            lastRssiDbm = lastRssiDbm,
            bestRssiDbm = bestRssiDbm,
            latitudeE7 = latitudeE7,
            longitudeE7 = longitudeE7,
            positionTimeMs = positionTimeMs,
            geoNetworkingStationType = geoNetworkingStationType,
        )

        companion object {
            fun fromJson(json: JSONObject): Record {
                val mac = json.getString("mac")
                require(mac.isNotBlank()) { "Missing MAC address" }
                return Record(mac).apply {
                    firstSeenMs = json.optLong("first")
                    lastSeenMs = json.optLong("last")
                    json.optJSONObject("types")?.let { types ->
                        val keys = types.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            val type = ItsPacketType.fromMessageId(key.toIntOrNull() ?: continue) ?: continue
                            typeCounts[type] = types.getInt(key)
                        }
                    }
                    if (!json.isNull("lastRssi")) lastRssiDbm = json.getInt("lastRssi")
                    if (!json.isNull("bestRssi")) bestRssiDbm = json.getInt("bestRssi")
                    if (!json.isNull("lat") && !json.isNull("lon")) {
                        latitudeE7 = json.getInt("lat")
                        longitudeE7 = json.getInt("lon")
                    }
                    positionTimeMs = json.optLong("positionTime")
                    if (json.has(KEY_GEONETWORKING_STATION_TYPE) && !json.isNull(KEY_GEONETWORKING_STATION_TYPE)) {
                        geoNetworkingStationType = json.getInt(KEY_GEONETWORKING_STATION_TYPE)
                    }
                }
            }
        }
    }

    companion object {
        internal fun encode(records: List<DiscoveredStation>): String {
            val stations = JSONArray()
            records.forEach { record ->
                stations.put(JSONObject()
                    .put("mac", record.macAddress)
                    .put("first", record.firstSeenMs)
                    .put("last", record.lastSeenMs)
                    .put("types", JSONObject().apply {
                        record.typeCounts.forEach { (type, count) -> put(type.messageId.toString(), count) }
                    })
                    .put("lastRssi", record.lastRssiDbm ?: JSONObject.NULL)
                    .put("bestRssi", record.bestRssiDbm ?: JSONObject.NULL)
                    .put("lat", record.latitudeE7 ?: JSONObject.NULL)
                    .put("lon", record.longitudeE7 ?: JSONObject.NULL)
                    .put("positionTime", record.positionTimeMs)
                    .put(KEY_GEONETWORKING_STATION_TYPE, record.geoNetworkingStationType ?: JSONObject.NULL))
            }
            return JSONObject().put(KEY_VERSION, JSON_VERSION).put(KEY_STATIONS, stations).toString()
        }

        const val MAX_STATIONS = 8_192

        const val MAX_ROAD_SIDE_UNITS = 8_192

        private const val MIN_LATITUDE_E7 = -900_000_000
        private const val MAX_LATITUDE_E7 = 900_000_000
        private const val MIN_LONGITUDE_E7 = -1_800_000_000
        private const val MAX_LONGITUDE_E7 = 1_800_000_000
        private const val MAC_ADDRESS_LEN = 6

        private const val JSON_VERSION = 1
        private const val KEY_VERSION = "version"
        private const val KEY_STATIONS = "stations"

        // "type" held a different value in older versions.
        private const val KEY_GEONETWORKING_STATION_TYPE = "gnStationType"
    }
}
