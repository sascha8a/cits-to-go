package org.opentrafficmap.citstogo.ui

import org.opentrafficmap.citstogo.ui.theme.ThemeMode
import org.opentrafficmap.citstogo.livemap.MapHistoryDays
import org.opentrafficmap.citstogo.livemap.MapStationTimeout
import org.opentrafficmap.citstogo.srem.SremProfile

internal val settingsUiFixture = SettingsUiState(
    mqttUri = "mqtt://localhost:1883",
    mqttEnabled = false,
    nodeId = "node-1",
    queueLength = "100",
    queueAgeSeconds = "0.2",
    mapStationTimeoutSeconds = MapStationTimeout.DEFAULT_SECONDS,
    mapHistoryDays = MapHistoryDays.ALL,
    txApproved = false,
    vehicleProfile = SremProfile.PEDESTRIAN,
    vehicleDimensions = emptyMap(),
    debugMenuEnabled = false,
    themeMode = ThemeMode.System,
    displayAlwaysOn = false,
    batteryOptimizationIgnored = true,
    notifyStationDiscovery = false,
    notifyAppUpdate = false,
    autoConnectOnPlugin = false,
    autoRecordOnPlugin = false,
    autoRecordFolderLabel = "",
)
