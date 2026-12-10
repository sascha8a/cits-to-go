package org.opentrafficmap.citstogo.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.data.PhonePlacement
import org.opentrafficmap.citstogo.data.SettingsEdit
import org.opentrafficmap.citstogo.data.UiPreferences
import org.opentrafficmap.citstogo.data.UiPreferencesStore
import org.opentrafficmap.citstogo.pcap.AutoRecording
import org.opentrafficmap.citstogo.ui.SettingsUiState
import org.opentrafficmap.citstogo.ui.StatusMessages
import org.opentrafficmap.citstogo.ui.screenState
import org.opentrafficmap.citstogo.ui.theme.ThemeMode

/** The Settings page. TX approval revocation lives in the shell, which owns the approval prompt. */
internal class SettingsViewModel(
    private val preferences: UiPreferencesStore,
    private val messages: StatusMessages,
) : ViewModel() {
    private val batteryOptimizationIgnored = MutableStateFlow(true)

    val state: StateFlow<SettingsUiState> = combine(preferences.state, batteryOptimizationIgnored, ::settingsState)
        .screenState(viewModelScope, settingsState(preferences.value, batteryOptimizationIgnored.value))

    fun setMqttEnabled(enabled: Boolean) = preferences.setMqttEnabled(enabled)
    fun setDebugMenuEnabled(enabled: Boolean) = preferences.setDebugMenuEnabled(enabled)
    fun setThemeMode(mode: ThemeMode) = preferences.setThemeMode(mode)
    fun setDisplayAlwaysOn(enabled: Boolean) = preferences.setDisplayAlwaysOn(enabled)
    fun setSmoothPosition(enabled: Boolean) = preferences.setSmoothPosition(enabled)
    fun setStationDiscoveryNotification(enabled: Boolean) = preferences.setNotifyStationDiscovery(enabled)
    fun setAppUpdateNotification(enabled: Boolean) = preferences.setNotifyAppUpdate(enabled)
    fun setAutoConnectOnPlugin(enabled: Boolean) = preferences.setAutoConnectOnPlugin(enabled)
    fun setAutoRecordOnPlugin(enabled: Boolean) = preferences.setAutoRecordOnPlugin(enabled)
    fun setPhonePlacement(placement: PhonePlacement, profile: SremProfile) = preferences.setPhonePlacement(placement, profile)
    fun save(edit: SettingsEdit) = preferences.save(edit)

    fun setAutoRecordFolder(uri: String) {
        preferences.setAutoRecordFolder(uri)
        messages.show("Auto PCAP folder set to ${AutoRecording.folderLabel(uri)}")
    }

    fun setBatteryOptimizationIgnored(ignored: Boolean) {
        batteryOptimizationIgnored.value = ignored
    }

    private fun settingsState(prefs: UiPreferences, batteryOptimizationIgnored: Boolean) = with(prefs) {
        SettingsUiState(
            mqttUri, mqttEnabled, nodeId, maxQueueLength, maxQueueAgeSeconds, mapStationTimeoutSeconds,
            mapHistoryDays, txApproved, vehicleProfile, vehicleDimensions, debugMenuEnabled, themeMode,
            displayAlwaysOn, batteryOptimizationIgnored, notifyStationDiscovery,
            notifyAppUpdate, autoConnectOnPlugin, autoRecordOnPlugin,
            AutoRecording.folderLabel(autoRecordFolderUri),
            retryIntervalSeconds = retryIntervalSeconds,
            giveUpSeconds = giveUpSeconds,
            smoothPosition = smoothPosition,
            phonePlacement = phonePlacement,
        )
    }
}
