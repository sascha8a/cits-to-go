package org.opentrafficmap.citstogo

import android.app.Application
import android.os.Build
import org.opentrafficmap.citstogo.data.AndroidSessionRepository
import org.opentrafficmap.citstogo.data.AppSettings
import org.opentrafficmap.citstogo.data.StationHistoryStorage
import org.opentrafficmap.citstogo.data.UiPreferencesStore
import org.opentrafficmap.citstogo.gnss.PotiDebug
import org.opentrafficmap.citstogo.gnss.PotiNode
import org.opentrafficmap.citstogo.ui.StatusMessages
import org.opentrafficmap.citstogo.ui.DevicePosition
import org.opentrafficmap.citstogo.ui.toDevicePosition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.opentrafficmap.citstogo.logging.AppLogging
import org.opentrafficmap.citstogo.transport.UsbPermissionBroker
import org.opentrafficmap.citstogo.update.AppUpdateNotifier
import java.io.File
import java.time.Instant
import java.util.logging.Logger

class CitsApplication : Application() {
    internal val settings by lazy { AppSettings(this) }
    internal val stationHistory by lazy { StationHistoryStorage(this) }
    internal val sessions by lazy { AndroidSessionRepository(this, stationHistory) }
    internal val updateNotifier by lazy { AppUpdateNotifier(this, settings) }
    internal val uiPreferences by lazy { UiPreferencesStore(settings) }
    internal val gnss by lazy { PotiNode(this, uiPreferences.state, File(filesDir, "poti")) }
    /** The position as the screens show it; changes only with a new estimate. */
    internal val devicePosition: StateFlow<DevicePosition?> by lazy {
        gnss.state.map { it.estimate }.distinctUntilChanged().map { it?.toDevicePosition() }
            .stateIn(CoroutineScope(SupervisorJob() + Dispatchers.Default), SharingStarted.Eagerly, null)
    }
    /** The PoTi node's inner poses; null unless the debug menu is on. */
    internal val potiDebug: StateFlow<PotiDebug?> by lazy {
        gnss.state.map { it.debug }.distinctUntilChanged()
            .stateIn(CoroutineScope(SupervisorJob() + Dispatchers.Default), SharingStarted.Eagerly, null)
    }
    internal val statusMessages by lazy { StatusMessages() }
    internal val usbPermissions by lazy { UsbPermissionBroker(this) }
    override fun onCreate() {
        super.onCreate()
        AppLogging.install()
        val build = "App ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}); " +
            "Android ${Build.VERSION.RELEASE} API ${Build.VERSION.SDK_INT}; ${Build.MANUFACTURER} ${Build.MODEL}"
        // noBackupFilesDir: the logs name nearby hardware and stay on the phone unless the user exports them.
        AppLogging.persist(File(noBackupFilesDir, "logs")) { "=== ${Instant.now()} $build" }
        Logger.getLogger("org.opentrafficmap.citstogo.Application").info(build)
    }
}
