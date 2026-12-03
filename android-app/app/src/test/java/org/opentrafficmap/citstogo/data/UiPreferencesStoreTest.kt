package org.opentrafficmap.citstogo.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.ui.theme.ThemeMode

class UiPreferencesStoreTest {
    private val prefs = InMemorySharedPreferences()

    @Test
    fun changesAreStoredAndSurviveANewStore() {
        val store = UiPreferencesStore(AppSettings(prefs))
        store.setTxApproved(true)
        store.setThemeMode(ThemeMode.Dark)
        store.setVehicleProfile(SremProfile.PASSENGER_CAR)

        assertTrue(store.value.txApproved)
        val reloaded = UiPreferencesStore(AppSettings(prefs)).value
        assertEquals(store.value, reloaded)
        assertEquals(SremProfile.PASSENGER_CAR, reloaded.vehicleProfile)
    }

    @Test
    fun savedSettingsAreShownAsStoredAfterNormalisation() {
        val store = UiPreferencesStore(AppSettings(prefs))
        store.save(
            SettingsEdit(
                mqtt = MqttSettingsEdit(brokerUri = "  mqtt://broker  ", nodeId = "  ", queueLength = "-1", queueAgeSeconds = "0.2506"),
                vehicleProfile = SremProfile.PASSENGER_CAR,
                vehicleDimensions = null,
                mapStationTimeoutSeconds = "",
                mapHistoryDays = "",
            ),
        )

        val saved = store.value
        assertEquals("mqtt://broker", saved.mqttUri)
        assertEquals("1", saved.maxQueueLength)
        assertTrue("a blank node ID keeps a generated one", saved.nodeId.isNotBlank())
        assertEquals(SremProfile.PASSENGER_CAR, saved.vehicleProfile)
        assertEquals(UiPreferencesStore(AppSettings(prefs)).value, saved)
    }
}
