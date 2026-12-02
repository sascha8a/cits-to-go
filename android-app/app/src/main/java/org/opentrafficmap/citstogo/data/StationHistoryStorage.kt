package org.opentrafficmap.citstogo.data

import android.content.Context
import android.content.SharedPreferences
import java.io.IOException
import org.opentrafficmap.citstogo.station.StationDiscoveryStore

internal data class SavedStationHistory(val encodedStations: String?, val macAddresses: Set<String>)
internal data class RestoredStationHistory(val stations: StationDiscoveryStore, val macAddresses: MutableSet<String>)

internal class StationHistoryStorage(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences(AppSettings.FILE_NAME, Context.MODE_PRIVATE))

    @Synchronized
    fun load(): SavedStationHistory = SavedStationHistory(
        encodedStations = prefs.getString(STATIONS, null),
        macAddresses = prefs.getStringSet(MAC_ADDRESSES, emptySet())
            .orEmpty().filterTo(mutableSetOf()) { it.isNotBlank() },
    )

    fun restore(): RestoredStationHistory {
        val saved = load()
        val stations = StationDiscoveryStore().apply {
            restore(saved.encodedStations)
            seedMacAddresses(saved.macAddresses)
        }
        return RestoredStationHistory(stations, saved.macAddresses.toMutableSet())
    }

    /** Persist the station table and its address counter in one durable edit. Call from an I/O worker. */
    @Synchronized
    fun save(encodedStations: String, macAddresses: Set<String>) {
        val saved = prefs.edit()
            .putString(STATIONS, encodedStations)
            .putStringSet(MAC_ADDRESSES, macAddresses)
            .commit()
        if (!saved) throw IOException("Could not save station history")
    }

    private companion object {
        const val STATIONS = "discovered_stations"
        const val MAC_ADDRESSES = "discovered_mac_addresses"
    }
}
