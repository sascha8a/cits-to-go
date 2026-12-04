package org.opentrafficmap.citstogo

import android.app.Application
import android.os.Build
import org.opentrafficmap.citstogo.data.AndroidSessionRepository
import org.opentrafficmap.citstogo.data.AppSettings
import org.opentrafficmap.citstogo.data.StationHistoryStorage
import org.opentrafficmap.citstogo.data.UiPreferencesStore
import org.opentrafficmap.citstogo.ui.DevicePositionStore
import org.opentrafficmap.citstogo.ui.StatusMessages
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
    internal val devicePosition by lazy { DevicePositionStore() }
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
