package org.opentrafficmap.citstogo.data

import android.content.Context
import android.content.SharedPreferences
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentrafficmap.citstogo.cam.CamInterval
import org.opentrafficmap.citstogo.cam.VehicleDimensions
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.station.StationDiscoveryStore

class SettingsPersistenceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "settings-test-${UUID.randomUUID()}"
    private val prefs: SharedPreferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val settings = AppSettings(prefs)

    @After
    fun cleanUp() {
        context.deleteSharedPreferences(name)
    }

    @Test
    fun legacyProfileKeysAreReadInOrder() {
        prefs.edit().putInt("cam_station_type", 2).apply()
        assertEquals(SremProfile.BICYCLE, settings.vehicleProfile)
        prefs.edit().putInt("srem_profile", 6).apply()
        assertEquals(SremProfile.PUBLIC_TRANSPORT_BUS, settings.vehicleProfile)
        settings.vehicleProfile = SremProfile.TRAM
        assertEquals(SremProfile.TRAM, settings.vehicleProfile)
        assertEquals(11, prefs.getInt("vehicle_type", 0))
    }

    @Test
    fun blankNodeIdIsRepairedOnceAndAFormSaveDoesNotToggleMqtt() {
        prefs.edit().putString("node_id", " ").putInt("mqtt_max_queue_length", -8).apply()
        val initial = settings.mqtt()
        assertTrue(initial.nodeId.matches(Regex("[0-9a-f]{12}")))
        assertEquals(1, initial.queueLength)
        assertEquals(initial.nodeId, AppSettings(prefs).mqtt().nodeId)
        settings.mqttEnabled = false

        val dimensions = VehicleDimensions(lengthDm = 51, widthDm = 22, trailer = VehicleDimensions.Trailer.NONE)
        settings.save(
            SettingsEdit(
                mqtt = MqttSettingsEdit(" mqtts://broker.example ", "", "25", "0.375"),
                vehicleProfile = SremProfile.PASSENGER_CAR,
                vehicleDimensions = dimensions,
                mapStationTimeoutSeconds = "15",
                mapHistoryDays = "30",
            ),
        )

        val restored = AppSettings(prefs)
        assertFalse(restored.mqttEnabled)
        assertEquals(initial.nodeId, restored.mqtt().nodeId)
        assertEquals("mqtts://broker.example", restored.mqtt().brokerUri)
        assertEquals(25, prefs.getInt("mqtt_max_queue_length", 0))
        assertEquals(375L, prefs.getLong("mqtt_max_queue_age_ms", 0))
        assertEquals(dimensions, restored.vehicleDimensions(SremProfile.PASSENGER_CAR))
        assertEquals(15, restored.mapStationTimeoutSeconds)
        assertEquals(30, restored.mapHistoryDays)
    }

    @Test
    fun liveMqttObserverReceivesOnlyToggleChangesUntilUnregistered() {
        val changes = mutableListOf<Boolean>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val stopObserving = settings.observeMqttEnabled { changes += settings.mqttEnabled }
            try {
                settings.notifyStationDiscovery = false
                settings.mqttEnabled = false
                settings.mqttEnabled = true
            } finally {
                stopObserving()
            }
            settings.mqttEnabled = false
        }
        assertEquals(listOf(false, true), changes)
    }

    @Test
    fun disablingDebugModeClampsTheStoredCamIntervalWhenRead() {
        prefs.edit().putInt("cam_interval_ms", CamInterval.STRESS_TEST_MIN_MS)
            .putBoolean("debug_menu_enabled", true).apply()
        assertEquals(CamInterval.STRESS_TEST_MIN_MS, settings.cam().intervalMs)
        settings.debugMenuEnabled = false
        assertEquals(CamInterval.STANDARD_MIN_MS, settings.cam().intervalMs)
    }

    @Test
    fun stationHistoryKeepsItsLegacyFormatAndCanBeCleared() {
        val mac = "02:00:00:00:00:01"
        val stations = StationDiscoveryStore().apply { seedMacAddresses(listOf(mac)) }
        prefs.edit().putString("discovered_stations", stations.encode())
            .putStringSet("discovered_mac_addresses", setOf(mac)).apply()
        val storage = StationHistoryStorage(prefs)
        val saved = storage.load()
        val restored = StationDiscoveryStore().apply { restore(saved.encodedStations) }
        assertEquals(setOf(mac), saved.macAddresses)
        assertEquals(listOf(mac), restored.snapshot().map { it.macAddress })

        restored.clear()
        storage.save(restored.encode(), emptySet())
        val cleared = storage.load()
        assertTrue(cleared.macAddresses.isEmpty())
        assertTrue(StationDiscoveryStore().apply { restore(cleared.encodedStations) }.snapshot().isEmpty())
    }
}
