package org.opentrafficmap.citstogo

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import org.opentrafficmap.citstogo.data.SessionCommand
import org.opentrafficmap.citstogo.data.SessionSnapshot
import org.opentrafficmap.citstogo.ui.EnrollmentViewModel
import org.opentrafficmap.citstogo.ui.EnrollmentState
import org.opentrafficmap.citstogo.ui.UsbAction
import org.opentrafficmap.citstogo.ui.MainViewModel
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import java.security.SecureRandom
import java.util.Locale
import kotlin.math.sqrt
import org.opentrafficmap.citstogo.bridge.AutoRecording
import org.opentrafficmap.citstogo.data.*
import org.opentrafficmap.citstogo.bridge.CitsBridgeService
import org.opentrafficmap.citstogo.bridge.ConnectionMode
import org.opentrafficmap.citstogo.cam.CamInterval
import org.opentrafficmap.citstogo.cam.VehicleDimensions
import org.opentrafficmap.citstogo.intersection.IntersectionSnapshot
import org.opentrafficmap.citstogo.livemap.MapHistoryDays
import org.opentrafficmap.citstogo.livemap.MapStationTimeout
import org.opentrafficmap.citstogo.bridge.ConnectionDiagnostics
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.station.StationTableState
import org.opentrafficmap.citstogo.update.CodebergAppUpdateChecker
import org.opentrafficmap.citstogo.util.parcelableExtra

class MainActivity : ComponentActivity(), SensorEventListener {
    private val enrollment: EnrollmentViewModel by viewModels()
    private val firmware: org.opentrafficmap.citstogo.ui.FirmwareViewModel by viewModels()
    private val model: MainViewModel by viewModels {
        MainViewModel.factory((application as CitsApplication).sessions)
    }
    private lateinit var usbManager: UsbManager
    private lateinit var locationManager: LocationManager
    private lateinit var sensorManager: SensorManager
    private var accelerometer: Sensor? = null
    private var devices: List<UsbDevice>
        get() = model.presentation.value.devices
        set(value) { model.update { it.copy(devices = value) } }
    private var selectedDeviceName: String?
        get() = model.presentation.value.selectedDeviceName
        set(value) { model.update { it.copy(selectedDeviceName = value) } }
    private var connectionMode: ConnectionMode
        get() = model.presentation.value.connectionMode
        set(value) { model.update { it.copy(connectionMode = value) } }
    private val status: SessionRuntime get() = model.session.value.runtime
    private var stationTableState: StationTableState
        get() = model.presentation.value.stationTableState
        set(value) { model.update { it.copy(stationTableState = value) } }
    private var mqttUri: String
        get() = model.presentation.value.mqttUri
        set(value) { model.update { it.copy(mqttUri = value) } }
    private var mqttEnabled: Boolean
        get() = model.presentation.value.mqttEnabled
        set(value) { model.update { it.copy(mqttEnabled = value) } }
    private var nodeId: String
        get() = model.presentation.value.nodeId
        set(value) { model.update { it.copy(nodeId = value) } }
    private var maxQueueLength: String
        get() = model.presentation.value.maxQueueLength
        set(value) { model.update { it.copy(maxQueueLength = value) } }
    private var maxQueueAgeSeconds: String
        get() = model.presentation.value.maxQueueAgeSeconds
        set(value) { model.update { it.copy(maxQueueAgeSeconds = value) } }
    private var logLine: String
        get() = model.presentation.value.logLine
        set(value) { model.update { it.copy(logLine = value) } }
    private var intersectionSortMode: IntersectionSortMode
        get() = model.presentation.value.intersectionSortMode
        set(value) { model.update { it.copy(intersectionSortMode = value) } }
    private var mapStationTimeoutSeconds: Int
        get() = model.presentation.value.mapStationTimeoutSeconds
        set(value) { model.update { it.copy(mapStationTimeoutSeconds = value) } }
    private var mapHistoryShown: Boolean
        get() = model.presentation.value.mapHistoryShown
        set(value) { model.update { it.copy(mapHistoryShown = value) } }
    private var mapHistoryDays: Int
        get() = model.presentation.value.mapHistoryDays
        set(value) { model.update { it.copy(mapHistoryDays = value) } }
    private var currentPosition: DevicePosition?
        get() = model.presentation.value.currentPosition
        set(value) { model.update { it.copy(currentPosition = value) } }
    private var sremProfile: SremProfile
        get() = model.presentation.value.sremProfile
        set(value) { model.update { it.copy(sremProfile = value) } }
    private var vehicleDimensions: Map<SremProfile, VehicleDimensions>
        get() = model.presentation.value.vehicleDimensions
        set(value) { model.update { it.copy(vehicleDimensions = value) } }
    private var camIntervalMs: String
        get() = model.presentation.value.camIntervalMs
        set(value) { model.update { it.copy(camIntervalMs = value) } }
    private var camRandomizationEnabled: Boolean
        get() = model.presentation.value.camRandomizationEnabled
        set(value) { model.update { it.copy(camRandomizationEnabled = value) } }
    private var camRandomizationIntervalSeconds: String
        get() = model.presentation.value.camRandomizationIntervalSeconds
        set(value) { model.update { it.copy(camRandomizationIntervalSeconds = value) } }
    private var txApproved: Boolean
        get() = model.presentation.value.txApproved
        set(value) { model.update { it.copy(txApproved = value) } }
    private var debugMenuEnabled: Boolean
        get() = model.presentation.value.debugMenuEnabled
        set(value) { model.update { it.copy(debugMenuEnabled = value) } }
    private var themeMode: ThemeMode
        get() = model.presentation.value.themeMode
        set(value) { model.update { it.copy(themeMode = value) } }
    private var displayAlwaysOnEnabled: Boolean
        get() = model.presentation.value.displayAlwaysOnEnabled
        set(value) { model.update { it.copy(displayAlwaysOnEnabled = value) } }
    private var batteryOptimizationIgnored: Boolean
        get() = model.presentation.value.batteryOptimizationIgnored
        set(value) { model.update { it.copy(batteryOptimizationIgnored = value) } }
    private var stationDiscoveryNotificationEnabled: Boolean
        get() = model.presentation.value.stationDiscoveryNotificationEnabled
        set(value) { model.update { it.copy(stationDiscoveryNotificationEnabled = value) } }
    private var appUpdateNotificationEnabled: Boolean
        get() = model.presentation.value.appUpdateNotificationEnabled
        set(value) { model.update { it.copy(appUpdateNotificationEnabled = value) } }
    private var autoConnectOnPluginEnabled: Boolean
        get() = model.presentation.value.autoConnectOnPluginEnabled
        set(value) { model.update { it.copy(autoConnectOnPluginEnabled = value) } }
    private var autoRecordOnPluginEnabled: Boolean
        get() = model.presentation.value.autoRecordOnPluginEnabled
        set(value) { model.update { it.copy(autoRecordOnPluginEnabled = value) } }
    /** Tree URI of the folder an automatic PCAP is named in, or null while none was chosen. */
    private var autoRecordFolderUri: String?
        get() = model.presentation.value.autoRecordFolderUri
        set(value) { model.update { it.copy(autoRecordFolderUri = value) } }
    private var txApprovalPromptState: TxApprovalPromptState
        get() = model.presentation.value.txApprovalPromptState
        set(value) { model.update { it.copy(txApprovalPromptState = value) } }
    private var enableCamAfterPermission: Boolean
        get() = model.enableCamAfterPermission
        set(value) { model.enableCamAfterPermission = value }
    private var wantsIntersectionLocation = false
    private var intersectionLocationActive = false
    private var lastShakeElapsedMs = 0L
    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val granted = grants.values.any { it }
        if (enableCamAfterPermission) {
            enableCamAfterPermission = false
            if (granted) {
                configureCam(true)
            } else {
                logLine = "Location permission denied; CAM remains off"
            }
        }
        if (wantsIntersectionLocation) {
            if (granted) {
                startIntersectionLocationUpdates()
            } else {
                logLine = "Location permission denied; position marker disabled"
            }
        }
    }

    private val bluetoothPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        java.util.logging.Logger.getLogger("org.opentrafficmap.citstogo.Permissions").info("Bluetooth permission result: $grants")
        if (grants.isNotEmpty() && grants.values.all { it }) {
            if (enrollment.state.value == EnrollmentState.BluetoothPermission) requestEnrollmentUsb() else startBridge()
        } else if (enrollment.state.value == EnrollmentState.BluetoothPermission) {
            enrollment.fail("Bluetooth permission was denied. Allow it in Android settings and retry.")
        } else {
            logLine = "Bluetooth permission denied"
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    private val createPcapLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result -> handleDocumentResult(result, ::startPcap) }

    private val openPcapLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result -> handleDocumentResult(result, ::startReplay) }

    private val openFirmwareLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result -> handleDocumentResult(result, firmware::selectCustomFirmware) }

    private val autoRecordFolderLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result -> handleDocumentResult(result, ::storeAutoRecordFolder) }

    private val intersectionLocationListener = LocationListener { location ->
        updateCurrentPosition(location)
    }

    private val usbPermissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != CitsBridgeService.ACTION_USB_PERMISSION) return
            val device = intent.parcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
            val pending = model.consumeUsbResult(intent.getLongExtra(EXTRA_USB_REQUEST, -1), device?.deviceName) ?: return
            refreshDevices()
            if (device != null && intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) && usbManager.hasPermission(device)) {
                selectedDeviceName = device.deviceName
                when (pending) {
                    UsbAction.Flash -> firmware.permissionGranted(device)?.let(::requestFlashPermission)
                    UsbAction.Enroll -> enrollment.enroll(device)
                    is UsbAction.Capture -> startBridge(pending.autoRecord)
                }
            } else cancelUsbAction(pending, "USB permission denied")
        }
    }

    private val usbDeviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != UsbManager.ACTION_USB_DEVICE_ATTACHED &&
                intent.action != UsbManager.ACTION_USB_DEVICE_DETACHED
            ) return
            if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED) {
                val device = intent.parcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                device?.deviceName?.let(model::usbDetached)?.let { cancelUsbAction(it, "USB receiver disconnected") }
            }
            refreshDevices()
            firmware.deviceChanged(connectedEspressifDevice())
        }
    }

    private fun onSessionChanged(snapshot: SessionSnapshot) {
        if (!snapshot.runtime.source.active) firmware.receiverStopped(connectedEspressifDevice())?.let(::requestFlashPermission)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        usbManager = getSystemService(USB_SERVICE) as UsbManager
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val prefs = getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE)
        if (!model.initialized) {
            connectionMode = ConnectionMode.fromWireValue(prefs.getString(PREF_CONNECTION_MODE, null))
            txApproved = prefs.getBoolean(CitsBridgeService.PREF_TX_APPROVED, false)
            debugMenuEnabled = prefs.getBoolean(CitsBridgeService.PREF_DEBUG_MENU_ENABLED, false)
            themeMode = ThemeMode.fromPreference(prefs.getString(PREF_THEME_MODE, null))
            displayAlwaysOnEnabled = prefs.getBoolean(PREF_DISPLAY_ALWAYS_ON, false)
            stationDiscoveryNotificationEnabled = prefs.getBoolean(CitsBridgeService.PREF_NOTIFY_STATION_DISCOVERY, true)
            appUpdateNotificationEnabled = prefs.getBoolean(CitsBridgeService.PREF_NOTIFY_APP_UPDATE, true)
            autoConnectOnPluginEnabled = prefs.getBoolean(PREF_AUTO_CONNECT_ON_PLUGIN, false)
            autoRecordOnPluginEnabled = prefs.getBoolean(PREF_AUTO_RECORD_ON_PLUGIN, false)
            // A folder the user moved or removed cannot be written to; treat it as none and ask for a new one.
            autoRecordFolderUri = prefs.getString(PREF_AUTO_RECORD_FOLDER, null)?.takeIf { AutoRecording.isTreeUri(it) }
            intersectionSortMode = IntersectionSortMode.fromPreference(
                prefs.getString(PREF_INTERSECTION_SORT_MODE, null),
            )
            stationTableState = StationTableState.decode(prefs.getString(PREF_STATION_TABLE_STATE, null))
            mapStationTimeoutSeconds = MapStationTimeout.clamp(
                prefs.getInt(PREF_MAP_STATION_TIMEOUT_S, MapStationTimeout.DEFAULT_SECONDS),
            )
            mapHistoryShown = prefs.getBoolean(PREF_MAP_HISTORY_SHOWN, false)
            mapHistoryDays = MapHistoryDays.clamp(prefs.getInt(PREF_MAP_HISTORY_DAYS, MapHistoryDays.ALL))
            mqttUri = prefs.getString(CitsBridgeService.PREF_MQTT_URI, CitsBridgeService.DEFAULT_MQTT_URI).orEmpty()
            mqttEnabled = prefs.getBoolean(CitsBridgeService.PREF_MQTT_ENABLED, true)
            nodeId = prefs.getString(CitsBridgeService.PREF_NODE_ID, null) ?: createAndStoreNodeId()
            maxQueueLength = prefs.getInt(
                CitsBridgeService.PREF_MQTT_MAX_QUEUE_LENGTH,
                CitsBridgeService.DEFAULT_MQTT_MAX_QUEUE_LENGTH,
            ).toString()
            maxQueueAgeSeconds = formatQueueAgeSeconds(
                prefs.getLong(
                    CitsBridgeService.PREF_MQTT_MAX_QUEUE_AGE_MS,
                    CitsBridgeService.DEFAULT_MQTT_MAX_QUEUE_AGE_MS,
                ),
            )
            sremProfile = SremProfile.fromPreferenceCode(
                when {
                    prefs.contains(CitsBridgeService.PREF_VEHICLE_TYPE) ->
                        prefs.getInt(CitsBridgeService.PREF_VEHICLE_TYPE, SremProfile.PEDESTRIAN.preferenceCode)
                    prefs.contains(CitsBridgeService.PREF_SREM_PROFILE) ->
                        prefs.getInt(CitsBridgeService.PREF_SREM_PROFILE, SremProfile.PEDESTRIAN.preferenceCode)
                    else -> prefs.getInt(
                        CitsBridgeService.PREF_CAM_STATION_TYPE,
                        SremProfile.PEDESTRIAN.preferenceCode,
                    )
                },
            )
            vehicleDimensions = SremProfile.entries.associateWith { loadVehicleDimensions(prefs, it) }
            // A stress interval survives a restart only while the debug menu is still on; off, the
            // bridge loads the same value up at the standard floor, and the page must not claim it.
            camIntervalMs = CamInterval.clamp(
                prefs.getInt(CitsBridgeService.PREF_CAM_INTERVAL_MS, CitsBridgeService.DEFAULT_CAM_INTERVAL_MS),
                debugMenuEnabled,
            ).toString()
            camRandomizationEnabled = prefs.getBoolean(CitsBridgeService.PREF_CAM_RANDOMIZE_MAC, true)
            camRandomizationIntervalSeconds = (prefs.getInt(
                CitsBridgeService.PREF_CAM_RANDOMIZATION_INTERVAL_MS,
                CitsBridgeService.DEFAULT_CAM_RANDOMIZATION_INTERVAL_MS,
            ) / 1_000).toString()
            model.initialized = true
        }
        applyDisplayAlwaysOn()
        batteryOptimizationIgnored = isIgnoringBatteryOptimizations()
        registerReceiverCompat(usbPermissionReceiver, IntentFilter(CitsBridgeService.ACTION_USB_PERMISSION))
        registerReceiverCompat(usbDeviceReceiver, IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        })
        requestNotificationPermission()
        checkForAppUpdate()
        refreshDevices()
        selectedDeviceName = selectedDeviceName ?: devices.firstOrNull()?.deviceName
        if (savedInstanceState == null) autoStartOnPlugIn(intent)
        firmware.deviceChanged(connectedEspressifDevice())
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.session.collect(::onSessionChanged)
            }
        }
        setContent {
            val state by model.uiState.collectAsStateWithLifecycle()
            val enrollmentState by enrollment.state.collectAsStateWithLifecycle()
            val presentation = state.presentation
            val session = state.session
            CitsTheme(themeMode = presentation.themeMode) {
                CitsApp(
                    devices = presentation.devices,
                    selectedDeviceName = presentation.selectedDeviceName,
                    onSelectDevice = { selectedDeviceName = it },
                    connectionMode = presentation.connectionMode,
                    onConnectionModeChange = {
                        connectionMode = it
                        getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE).edit()
                            .putString(PREF_CONNECTION_MODE, it.wireValue)
                            .apply()
                    },
                    mqttUri = presentation.mqttUri,
                    onMqttUriChange = { mqttUri = it },
                    mqttEnabled = presentation.mqttEnabled,
                    onMqttEnabledChange = ::updateMqttEnabled,
                    nodeId = presentation.nodeId,
                    onNodeIdChange = { nodeId = it },
                    maxQueueLength = presentation.maxQueueLength,
                    onMaxQueueLengthChange = { maxQueueLength = it },
                    maxQueueAgeSeconds = presentation.maxQueueAgeSeconds,
                    onMaxQueueAgeSecondsChange = { maxQueueAgeSeconds = it },
                    status = session.runtime,
                    discoveredStations = session.stations.stations,
                    stationTableState = presentation.stationTableState,
                    onStationTableStateChange = ::updateStationTableState,
                    onStationColumnWidthChange = { column, width ->
                        // Live preview while dragging; the value is stored when the finger lifts.
                        stationTableState = stationTableState.withWidth(column, width)
                    },
                    onStationColumnWidthChangeFinished = ::persistStationTableState,
                    onClearDiscoveredStations = { includeRoadSideUnits ->
                        model.dispatch(SessionCommand.ClearStations(includeRoadSideUnits))
                    },
                    logLine = presentation.logLine,
                    intersectionSnapshots = session.intersections,
                    liveMapSnapshot = session.map,
                    mapStationTimeoutSeconds = presentation.mapStationTimeoutSeconds,
                    roadSideUnits = session.stations.roadSideUnits,
                    mapHistoryShown = presentation.mapHistoryShown,
                    onMapHistoryShownChange = ::updateMapHistoryShown,
                    mapHistoryDays = presentation.mapHistoryDays,
                    intersectionSortMode = presentation.intersectionSortMode,
                    onIntersectionSortModeChange = ::updateIntersectionSortMode,
                    currentPosition = presentation.currentPosition,
                    bluetoothEnrollmentRunning = enrollmentState.busy,
                    bluetoothEnrollmentMessage = enrollmentState.message,
                    bluetoothEnrollmentError = enrollmentState is EnrollmentState.Failed,
                    onRefresh = ::refreshDevices,
                    onEnrollBluetooth = ::requestBluetoothEnrollment,
                    onStart = ::requestConnectionThenStart,
                    onStop = ::stopBridge,
                    onStartPcap = ::choosePcapFile,
                    onStopPcap = ::stopPcap,
                    onStartReplay = ::chooseReplayFile,
                    onStopReplay = ::stopReplay,
                    camIntervalMs = presentation.camIntervalMs,
                    onCamIntervalChange = { camIntervalMs = it },
                    camRandomizationEnabled = presentation.camRandomizationEnabled,
                    onCamRandomizationEnabledChange = { camRandomizationEnabled = it },
                    camRandomizationIntervalSeconds = presentation.camRandomizationIntervalSeconds,
                    onCamRandomizationIntervalChange = { camRandomizationIntervalSeconds = it },
                    onConfigureCam = ::configureCam,
                    sremProfile = presentation.sremProfile,
                    onSelectVehicleProfile = ::selectVehicleProfile,
                    vehicleDimensions = presentation.vehicleDimensions,
                    onSaveVehicleDimensions = ::saveVehicleDimensions,
                    txApproved = presentation.txApproved,
                    debugMenuEnabled = presentation.debugMenuEnabled,
                    onDebugMenuEnabledChange = { enabled ->
                        debugMenuEnabled = enabled
                        getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE).edit()
                            .putBoolean(CitsBridgeService.PREF_DEBUG_MENU_ENABLED, enabled)
                            .apply()
                        // Taking the stress-test range away must not leave a broadcast in it: the page
                        // goes back to the standard floor and a running CAM takes it over at once.
                        if (!enabled && CamInterval.outsideStandard(camIntervalMs)) {
                            camIntervalMs = CamInterval.STANDARD_MIN_MS.toString()
                            if (status.tx.camEnabled) configureCam(true)
                        }
                    },
                    themeMode = presentation.themeMode,
                    onThemeModeChange = { mode ->
                        themeMode = mode
                        getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE).edit()
                            .putString(PREF_THEME_MODE, mode.name)
                            .apply()
                    },
                    displayAlwaysOnEnabled = presentation.displayAlwaysOnEnabled,
                    onDisplayAlwaysOnEnabledChange = { enabled ->
                        displayAlwaysOnEnabled = enabled
                        getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE).edit()
                            .putBoolean(PREF_DISPLAY_ALWAYS_ON, enabled)
                            .apply()
                        applyDisplayAlwaysOn()
                    },
                    batteryOptimizationIgnored = presentation.batteryOptimizationIgnored,
                    onOpenBatteryOptimizationSettings = ::openBatteryOptimizationSettings,
                    stationDiscoveryNotificationEnabled = presentation.stationDiscoveryNotificationEnabled,
                    onStationDiscoveryNotificationChange = { enabled ->
                        stationDiscoveryNotificationEnabled = enabled
                        getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE).edit()
                            .putBoolean(CitsBridgeService.PREF_NOTIFY_STATION_DISCOVERY, enabled)
                            .apply()
                    },
                    appUpdateNotificationEnabled = presentation.appUpdateNotificationEnabled,
                    onAppUpdateNotificationChange = { enabled ->
                        appUpdateNotificationEnabled = enabled
                        getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE).edit()
                            .putBoolean(CitsBridgeService.PREF_NOTIFY_APP_UPDATE, enabled)
                            .apply()
                    },
                    autoConnectOnPluginEnabled = presentation.autoConnectOnPluginEnabled,
                    onAutoConnectOnPluginChange = ::updateAutoConnectOnPlugin,
                    autoRecordOnPluginEnabled = presentation.autoRecordOnPluginEnabled,
                    onAutoRecordOnPluginChange = ::updateAutoRecordOnPlugin,
                    // Empty until a folder was chosen; the Settings page then says what it means.
                    autoRecordFolderLabel = AutoRecording.folderLabel(presentation.autoRecordFolderUri),
                    onChooseAutoRecordFolder = ::chooseAutoRecordFolder,
                    txApprovalPromptState = presentation.txApprovalPromptState,
                    onGrantTxApproval = ::grantTxApproval,
                    onDismissTxApproval = { txApprovalPromptState = TxApprovalPromptState.Hidden },
                    onFinishTxApproval = { txApprovalPromptState = TxApprovalPromptState.Hidden },
                    onRevokeTxApproval = ::revokeTxApproval,
                    onSendSrem = ::sendSrem,
                    onIntersectionLocationActiveChange = ::setIntersectionLocationActive,
                    flashingState = firmware.state.collectAsStateWithLifecycle().value,
                    flashingLog = firmware.log.collectAsStateWithLifecycle().value,
                    onFlashingPageActive = ::setFlashingPageActive,
                    onRetryFirmwareRelease = { firmware.loadReleaseList(force = true) },
                    onSelectFirmwareRelease = firmware::selectFirmwareRelease,
                    onChooseCustomFirmware = ::chooseCustomFirmware,
                    onUseReleaseFirmware = firmware::useReleaseFirmware,
                    onFlashFirmware = ::requestFirmwareFlash,
                    onSaveSettings = { updatedMqttUri, updatedNodeId, updatedMaxQueueLength, updatedMaxQueueAgeSeconds, updatedSremProfile, updatedMapStationTimeoutSeconds, updatedMapHistoryDays ->
                        mqttUri = updatedMqttUri
                        nodeId = updatedNodeId
                        maxQueueLength = updatedMaxQueueLength
                        maxQueueAgeSeconds = updatedMaxQueueAgeSeconds
                        sremProfile = updatedSremProfile
                        saveSettings(
                            updatedMqttUri,
                            updatedNodeId,
                            updatedMaxQueueLength,
                            updatedMaxQueueAgeSeconds,
                            updatedSremProfile,
                            MapStationTimeout.parse(updatedMapStationTimeoutSeconds),
                            MapHistoryDays.parse(updatedMapHistoryDays),
                        )
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshDevices()
        // The bridge asks once for the USB grant a sleeping phone can cost it, and it cannot show that
        // prompt from the background. Coming back to the foreground is the first moment it can, and the
        // status the bridge answers with replaces whatever this screen remembered from the sleep.
        if (status.source is SourceState.Live) model.dispatch(SessionCommand.Reconnect)
        batteryOptimizationIgnored = isIgnoringBatteryOptimizations()
        if (!txApproved) startTxShakeDetection()
        if (wantsIntersectionLocation) {
            startOrRequestIntersectionLocation()
        }
    }

    override fun onPause() {
        stopTxShakeDetection()
        stopIntersectionLocationUpdates()
        super.onPause()
    }

    override fun onDestroy() {
        stopIntersectionLocationUpdates()
        runCatching { unregisterReceiver(usbPermissionReceiver) }
        runCatching { unregisterReceiver(usbDeviceReceiver) }
        super.onDestroy()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (txApproved ||
            txApprovalPromptState != TxApprovalPromptState.Hidden ||
            event.sensor.type != Sensor.TYPE_ACCELEROMETER
        ) return
        val x = event.values.getOrNull(0) ?: return
        val y = event.values.getOrNull(1) ?: return
        val z = event.values.getOrNull(2) ?: return
        val gForce = sqrt((x * x + y * y + z * z).toDouble()).toFloat() / SensorManager.GRAVITY_EARTH
        val now = SystemClock.elapsedRealtime()
        if (gForce >= TX_SHAKE_THRESHOLD_G && now - lastShakeElapsedMs >= TX_SHAKE_COOLDOWN_MS) {
            lastShakeElapsedMs = now
            txApprovalPromptState = TxApprovalPromptState.Ready
            logLine = "Shake detected; TX approval slider unlocked"
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun handleDocumentResult(result: ActivityResult, onUriSelected: (Uri) -> Unit) {
        if (result.resultCode != RESULT_OK) return
        val data = result.data ?: return
        val uri = data.data ?: return
        val read = data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0
        val write = data.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0
        if (read || write) {
            val flags = (if (read) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                (if (write) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
            runCatching { contentResolver.takePersistableUriPermission(uri, flags) }
        }
        onUriSelected(uri)
    }

    private fun requestBluetoothEnrollment() {
        if (firmware.usbReserved || enrollment.state.value.busy) return
        if (status.source.active) {
            enrollment.fail("Stop the active connection before enrollment.")
            return
        }
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            enrollment.awaitBluetooth()
            bluetoothPermissionLauncher.launch(missing.toTypedArray())
            return
        }
        requestEnrollmentUsb()
    }

    private fun requestEnrollmentUsb() {
        val device = devices.firstOrNull { it.deviceName == selectedDeviceName } ?: devices.firstOrNull()
        if (device == null) {
            enrollment.fail("Connect CITS-to-go by USB, then try again.")
            return
        }
        if (device.vendorId != ESPRESSIF_USB_VENDOR_ID ||
            device.productId != ESPRESSIF_USB_JTAG_SERIAL_PRODUCT_ID
        ) {
            enrollment.fail("Select the connected CITS-to-go USB device, then try again.")
            return
        }
        selectedDeviceName = device.deviceName
        if (usbManager.hasPermission(device)) {
            enrollment.enroll(device)
            return
        }
        if (requestUsbPermission(device, UsbAction.Enroll)) enrollment.awaitUsb()
    }

    private fun requestUsbPermission(device: UsbDevice, action: UsbAction): Boolean {
        val request = model.awaitUsbPermission(device.deviceName, action) ?: run {
            cancelUsbAction(action, "Another USB request is pending")
            return false
        }
        val intent = Intent(CitsBridgeService.ACTION_USB_PERMISSION).setPackage(packageName)
            .putExtra(EXTRA_USB_REQUEST, request)
        val flags = PendingIntent.FLAG_ONE_SHOT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return try {
            usbManager.requestPermission(device, PendingIntent.getBroadcast(this, request.toInt(), intent, flags))
            true
        } catch (e: RuntimeException) {
            model.consumeUsbResult(request, device.deviceName)
            cancelUsbAction(action, e.message ?: "Could not request USB permission")
            false
        }
    }

    private fun cancelUsbAction(action: UsbAction, reason: String) {
        when (action) {
            UsbAction.Flash -> firmware.permissionFailed(reason)
            UsbAction.Enroll -> enrollment.fail(reason)
            is UsbAction.Capture -> logLine = reason
        }
    }

    private fun requestConnectionThenStart() {
        if (firmware.usbReserved || enrollment.state.value.busy) return
        if (connectionMode == ConnectionMode.BLUETOOTH) {
            requestBluetoothThenStart()
        } else {
            requestUsbThenStart()
        }
    }

    private fun requestBluetoothThenStart() {
        java.util.logging.Logger.getLogger("org.opentrafficmap.citstogo.Permissions").info(
            "Bluetooth start requested: ${ConnectionDiagnostics.bluetoothPermissions(this)}",
        )
        saveSettings()
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) {
            startBridge()
        } else {
            bluetoothPermissionLauncher.launch(missing.toTypedArray())
            java.util.logging.Logger.getLogger("org.opentrafficmap.citstogo.Permissions").info("Bluetooth permission prompt launched: missing=$missing")
            logLine = "Requesting Bluetooth permission"
        }
    }

    private fun requestUsbThenStart(autoStartRecord: Boolean? = null) {
        java.util.logging.Logger.getLogger("org.opentrafficmap.citstogo.Permissions").info("USB start requested; selected=$selectedDeviceName")
        saveSettings()
        refreshDevices()
        val device = devices.firstOrNull { it.deviceName == selectedDeviceName } ?: devices.firstOrNull()
        if (device == null) {
            startBridge(autoStartRecord)
            return
        }
        selectedDeviceName = device.deviceName
        if (usbManager.hasPermission(device)) {
            startBridge(autoStartRecord)
            return
        }
        if (requestUsbPermission(device, UsbAction.Capture(autoStartRecord))) logLine = "Requesting USB permission"
    }

    /**
     * Does what the two plug-in settings asked for, and only when the plug-in itself opened the app.
     * The attach intent the manifest device filter matches arrives as this activity's launch intent, so
     * that is the moment the settings were meant for; a receiver plugged in while the app is already
     * showing stays the user's affair. The activity cannot tell whether the bridge is already capturing,
     * because its status arrives by broadcast and is still the default here, so a plug-in start goes to
     * [CitsBridgeService.ACTION_AUTO_START], which the service refuses when something already runs.
     */
    private fun autoStartOnPlugIn(launchIntent: Intent?) {
        if (launchIntent?.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return
        val device = launchIntent.parcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE) ?: return
        if (!AutoRecording.isReceiver(device.vendorId)) return
        val plan = AutoRecording.plan(
            autoConnectEnabled = autoConnectOnPluginEnabled,
            autoRecordEnabled = autoRecordOnPluginEnabled,
            folderChosen = AutoRecording.isTreeUri(autoRecordFolderUri),
            connectionActive = status.source.active,
            replayActive = status.source.replaying,
            usbTransport = connectionMode == ConnectionMode.USB,
            flashing = firmware.usbReserved || enrollment.state.value.busy,
        )
        plan.notice?.let { logLine = it }
        if (!plan.startConnection) return
        java.util.logging.Logger.getLogger("org.opentrafficmap.citstogo.Plugin").info(
            "Plug-in start: device=${device.deviceName} record=${plan.record} " +
                "folder=${AutoRecording.folderLabel(autoRecordFolderUri)}",
        )
        selectedDeviceName = device.deviceName
        requestUsbThenStart(autoStartRecord = plan.record)
    }

    private fun updateAutoConnectOnPlugin(enabled: Boolean) {
        autoConnectOnPluginEnabled = enabled
        getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE).edit()
            .putBoolean(PREF_AUTO_CONNECT_ON_PLUGIN, enabled)
            .apply()
    }

    private fun updateAutoRecordOnPlugin(enabled: Boolean) {
        autoRecordOnPluginEnabled = enabled
        getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE).edit()
            .putBoolean(PREF_AUTO_RECORD_ON_PLUGIN, enabled)
            .apply()
    }

    private fun chooseAutoRecordFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            )
        autoRecordFolderLauncher.launch(intent)
    }

    /** The grant [handleDocumentResult] persisted outlives the app, so the bridge can name files in the folder. */
    private fun storeAutoRecordFolder(uri: Uri) {
        autoRecordFolderUri = uri.toString()
        getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE).edit()
            .putString(PREF_AUTO_RECORD_FOLDER, autoRecordFolderUri)
            .apply()
        logLine = "Auto PCAP folder set to ${AutoRecording.folderLabel(autoRecordFolderUri)}"
    }

    private fun setFlashingPageActive(active: Boolean) {
        if (!active) return
        refreshDevices()
        firmware.deviceChanged(connectedEspressifDevice())
        firmware.loadReleaseList()
    }

    private fun requestFirmwareFlash() {
        if (enrollment.state.value.busy) return
        firmware.requestFlash(connectedEspressifDevice())?.let(::requestFlashPermission)
    }

    private fun requestFlashPermission(device: UsbDevice) {
        requestUsbPermission(device, UsbAction.Flash)
    }

    private fun chooseCustomFirmware() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/octet-stream")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        openFirmwareLauncher.launch(intent)
    }

    private fun connectedEspressifDevice(): UsbDevice? = devices.firstOrNull {
        it.vendorId == ESPRESSIF_USB_VENDOR_ID && it.productId == ESPRESSIF_USB_JTAG_SERIAL_PRODUCT_ID
    }

    private fun startBridge(autoStartRecord: Boolean? = null) {
        saveSettings()
        model.startCapture(autoStartRecord)
    }

    private fun stopBridge() {
        model.dispatch(SessionCommand.Stop)
    }

    private fun choosePcapFile() {
        val title = "cits-${System.currentTimeMillis()}.pcap"
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/vnd.tcpdump.pcap")
            .putExtra(Intent.EXTRA_TITLE, title)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        createPcapLauncher.launch(intent)
    }

    private fun startPcap(uri: Uri) { model.dispatch(SessionCommand.Record(uri.toString())) }

    private fun stopPcap() {
        model.dispatch(SessionCommand.StopRecording)
    }

    private fun chooseReplayFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/vnd.tcpdump.pcap")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        openPcapLauncher.launch(intent)
    }

    private fun startReplay(uri: Uri) {
        saveSettings()
        model.replay(uri.toString())
    }

    private fun stopReplay() {
        model.dispatch(SessionCommand.StopReplay)
    }

    private fun configureCam(enabled: Boolean) {
        if (enabled && !txApproved) {
            logLine = "TX approval is required before CAM broadcast"
            return
        }
        if (enabled &&
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) {
            enableCamAfterPermission = true
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
            )
            return
        }
        val interval = CamInterval.parse(camIntervalMs, stressTestEnabled = debugMenuEnabled)
        camIntervalMs = interval.toString()
        val randomizationIntervalMs = camRandomizationIntervalSeconds.toLongOrNull()
            ?.times(1_000L)
            ?.coerceIn(
                CitsBridgeService.MIN_CAM_RANDOMIZATION_INTERVAL_MS.toLong(),
                CitsBridgeService.MAX_CAM_RANDOMIZATION_INTERVAL_MS.toLong(),
            )
            ?.toInt()
            ?: CitsBridgeService.DEFAULT_CAM_RANDOMIZATION_INTERVAL_MS
        camRandomizationIntervalSeconds = (randomizationIntervalMs / 1_000).toString()
        model.dispatch(SessionCommand.ConfigureCam(enabled, sremProfile.stationType, interval,
            camRandomizationEnabled, randomizationIntervalMs, VehicleDimensions.of(sremProfile, vehicleDimensions)))
    }

    /** The stored size of [profile], else its defaults. Every save writes all three keys, also for a cyclist. */
    private fun loadVehicleDimensions(prefs: SharedPreferences, profile: SremProfile): VehicleDimensions {
        val code = profile.preferenceCode
        if (!prefs.contains(PREF_VEHICLE_LENGTH_DM_PREFIX + code)) return VehicleDimensions.defaults(profile)
        return VehicleDimensions(
            lengthDm = prefs.getInt(PREF_VEHICLE_LENGTH_DM_PREFIX + code, 0).takeIf { it > 0 },
            widthDm = prefs.getInt(PREF_VEHICLE_WIDTH_DM_PREFIX + code, 0).takeIf { it > 0 },
            trailer = VehicleDimensions.Trailer.fromCode(prefs.getInt(PREF_VEHICLE_TRAILER_PREFIX + code, 0)),
        )
    }

    /** Stores the size of [profile]; a running CAM broadcast of that profile takes it over at once. */
    private fun saveVehicleDimensions(profile: SremProfile, dimensions: VehicleDimensions) {
        vehicleDimensions = vehicleDimensions + (profile to dimensions)
        val code = profile.preferenceCode
        getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE).edit()
            .putInt(PREF_VEHICLE_LENGTH_DM_PREFIX + code, dimensions.lengthDm ?: 0)
            .putInt(PREF_VEHICLE_WIDTH_DM_PREFIX + code, dimensions.widthDm ?: 0)
            .putInt(PREF_VEHICLE_TRAILER_PREFIX + code, dimensions.trailer.code)
            .apply()
        if (profile == sremProfile && status.tx.camEnabled) configureCam(true)
    }

    /** A profile picked outside the settings is stored at once, and a running CAM broadcast switches to it. */
    private fun selectVehicleProfile(profile: SremProfile) {
        sremProfile = profile
        getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE).edit()
            .putInt(CitsBridgeService.PREF_VEHICLE_TYPE, profile.preferenceCode)
            .apply()
        if (status.tx.camEnabled) configureCam(true)
    }

    private fun sendSrem(snapshot: IntersectionSnapshot, inboundLaneId: Int, outboundLaneId: Int) {
        if (!txApproved) {
            logLine = "TX approval is required before SREM"
            return
        }
        val map = snapshot.map ?: run {
            logLine = "SREM requires MAPEM geometry"
            return
        }
        val position = currentPosition ?: run {
            logLine = "SREM requires a fresh location"
            return
        }
        val nowMs = System.currentTimeMillis()
        if (position.timeMs !in (nowMs - SREM_MAX_LOCATION_AGE_MS)..(nowMs + 1_000L)) {
            logLine = "SREM requires a fresh location"
            return
        }
        model.dispatch(SessionCommand.SendSrem(map.key.region, map.key.id, inboundLaneId, outboundLaneId,
            position.latitudeE7, position.longitudeE7, position.timeMs,
            sremPackageRequestTimeMs(map, inboundLaneId, position, sremProfile, nowMs),
            position.heading, position.accuracyM != null, sremProfile.preferenceCode))
        logLine = "SREM request submitted"
    }

    private fun grantTxApproval() {
        txApproved = true
        txApprovalPromptState = TxApprovalPromptState.Granting
        getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE).edit()
            .putBoolean(CitsBridgeService.PREF_TX_APPROVED, true)
            .apply()
        stopTxShakeDetection()
        logLine = "TX approval granted"
    }

    private fun revokeTxApproval() {
        txApproved = false
        txApprovalPromptState = TxApprovalPromptState.Hidden
        getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE).edit()
            .putBoolean(CitsBridgeService.PREF_TX_APPROVED, false)
            .apply()
        if (status.source.active || status.tx.camEnabled) {
            model.dispatch(SessionCommand.RevokeTxApproval)
        }
        startTxShakeDetection()
        logLine = "TX approval revoked"
    }

    private fun startTxShakeDetection() {
        val sensor = accelerometer ?: run {
            logLine = "Accelerometer unavailable; TX approval cannot be granted on this device"
            return
        }
        sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
    }

    private fun stopTxShakeDetection() {
        if (::sensorManager.isInitialized) {
            sensorManager.unregisterListener(this)
        }
    }

    /**
     * Applies the Display Always On preference. The window flag keeps the screen awake only while
     * this activity is in the foreground, so the phone sleeps normally as soon as the app leaves it.
     */
    private fun applyDisplayAlwaysOn() {
        if (displayAlwaysOnEnabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    /**
     * Whether Android may optimise this app away — the state that decides whether the capture's wake
     * lock is honoured at all. A wake lock held by an optimised application is ignored while the device
     * idles, and the receiver then stops being polled with the screen off, which is the failure the
     * Settings card explains.
     */
    private fun isIgnoringBatteryOptimizations(): Boolean = runCatching {
        (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
    }.getOrDefault(true)

    /**
     * Opens the system's own battery-optimisation list rather than asking for the exemption directly.
     *
     * Google Play reserves the one-tap request for a narrower set of apps than this, and a capture does
     * not depend on winning it in one tap. The app details screen is the fallback for a ROM that ships
     * without the list activity, which is one more thing OEMs have chosen not to standardise.
     */
    private fun openBatteryOptimizationSettings() {
        val opened = runCatching {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }.recoverCatching {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.fromParts("package", packageName, null)),
            )
        }.isSuccess
        logLine = if (opened) {
            "Pick ${getString(R.string.app_name)} in the list and choose Unrestricted."
        } else {
            "This phone has no battery settings to open."
        }
    }

    private fun setIntersectionLocationActive(active: Boolean) {
        wantsIntersectionLocation = active
        if (active) {
            startOrRequestIntersectionLocation()
        } else {
            stopIntersectionLocationUpdates()
        }
    }

    private fun updateIntersectionSortMode(sortMode: IntersectionSortMode) {
        intersectionSortMode = sortMode
        getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE).edit()
            .putString(PREF_INTERSECTION_SORT_MODE, sortMode.name)
            .apply()
    }

    private fun updateMapHistoryShown(shown: Boolean) {
        mapHistoryShown = shown
        getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE).edit()
            .putBoolean(PREF_MAP_HISTORY_SHOWN, shown)
            .apply()
    }

    /** Keeps the discovery table's sorting, filters and column widths across visits and restarts. */
    private fun updateStationTableState(state: StationTableState) {
        stationTableState = state
        persistStationTableState()
    }

    /** Stores the current view as it is, for the end of a column-width drag. */
    private fun persistStationTableState() {
        getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE).edit()
            .putString(PREF_STATION_TABLE_STATE, stationTableState.encode())
            .apply()
    }

    private fun startOrRequestIntersectionLocation() {
        if (!hasLocationPermission()) {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
            )
            return
        }
        startIntersectionLocationUpdates()
    }

    private fun startIntersectionLocationUpdates() {
        if (!hasLocationPermission() || intersectionLocationActive) return
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try {
                locationManager.getLastKnownLocation(provider)?.let(::updateCurrentPosition)
                if (locationManager.isProviderEnabled(provider)) {
                    locationManager.requestLocationUpdates(
                        provider,
                        INTERSECTION_LOCATION_MIN_TIME_MS,
                        0f,
                        intersectionLocationListener,
                        Looper.getMainLooper(),
                    )
                    intersectionLocationActive = true
                }
            } catch (e: SecurityException) {
                logLine = "Location unavailable: ${e.message}"
            } catch (e: IllegalArgumentException) {
                logLine = "Location unavailable: ${e.message}"
            }
        }
        if (!intersectionLocationActive) {
            logLine = "Location provider disabled; position marker unavailable"
        }
    }

    private fun stopIntersectionLocationUpdates() {
        if (!::locationManager.isInitialized || !intersectionLocationActive) return
        runCatching { locationManager.removeUpdates(intersectionLocationListener) }
        intersectionLocationActive = false
    }

    private fun updateCurrentPosition(location: Location) {
        val previous = currentPosition
        if (previous == null ||
            location.time >= previous.timeMs ||
            (location.hasAccuracy() && (previous.accuracyM == null || location.accuracy < previous.accuracyM))
        ) {
            currentPosition = DevicePosition.from(location)
        }
    }

    private fun hasLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun refreshDevices() {
        val logger = java.util.logging.Logger.getLogger("org.opentrafficmap.citstogo.USB.Discovery")
        logger.fine("Refreshing USB inventory; previous selection=$selectedDeviceName USB host=${packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)}")
        devices = usbManager.deviceList.values.sortedWith(compareByDescending<UsbDevice> { it.vendorId == 0x303A }.thenBy { it.deviceName })
        if (selectedDeviceName == null || devices.none { it.deviceName == selectedDeviceName }) {
            selectedDeviceName = devices.firstOrNull()?.deviceName
        }
        logger.fine("USB inventory: count=${devices.size} selected=$selectedDeviceName")
        devices.forEach { logger.fine(ConnectionDiagnostics.usb(it, usbManager)) }
        if (devices.isEmpty()) logger.warning("Android UsbManager reports no attached USB devices")
    }

    private fun saveSettings(
        mqttUriValue: String = mqttUri,
        nodeIdValue: String = nodeId,
        maxQueueLengthValue: String = maxQueueLength,
        maxQueueAgeSecondsValue: String = maxQueueAgeSeconds,
        sremProfileValue: SremProfile = sremProfile,
        mapStationTimeoutSecondsValue: Int = mapStationTimeoutSeconds,
        mapHistoryDaysValue: Int = mapHistoryDays,
    ) {
        val parsedMaxQueueLength = parseMaxQueueLength(maxQueueLengthValue)
        val parsedMaxQueueAgeMs = parseMaxQueueAgeMs(maxQueueAgeSecondsValue)
        mqttUri = mqttUriValue.trim()
        nodeId = nodeIdValue.trim()
        maxQueueLength = parsedMaxQueueLength.toString()
        maxQueueAgeSeconds = formatQueueAgeSeconds(parsedMaxQueueAgeMs)
        sremProfile = sremProfileValue
        mapStationTimeoutSeconds = mapStationTimeoutSecondsValue
        mapHistoryDays = mapHistoryDaysValue
        getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE).edit()
            .putString(CitsBridgeService.PREF_MQTT_URI, mqttUri)
            .putString(CitsBridgeService.PREF_NODE_ID, nodeId)
            .putInt(CitsBridgeService.PREF_MQTT_MAX_QUEUE_LENGTH, parsedMaxQueueLength)
            .putLong(CitsBridgeService.PREF_MQTT_MAX_QUEUE_AGE_MS, parsedMaxQueueAgeMs)
            .putInt(CitsBridgeService.PREF_VEHICLE_TYPE, sremProfile.preferenceCode)
            .putInt(PREF_MAP_STATION_TIMEOUT_S, mapStationTimeoutSeconds)
            .putInt(PREF_MAP_HISTORY_DAYS, mapHistoryDays)
            .apply()
    }

    /**
     * Stores the MQTT switch and tells a running capture to connect or disconnect right away, so
     * CAM only reception tests do not need a restart. The value is read again on the next start.
     */
    private fun updateMqttEnabled(enabled: Boolean) {
        getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE).edit()
            .putBoolean(CitsBridgeService.PREF_MQTT_ENABLED, enabled)
            .apply()
        model.setMqttEnabled(enabled)
    }

    private fun parseMaxQueueLength(value: String): Int = model.parseMaxQueueLength(value)

    private fun parseMaxQueueAgeMs(value: String): Long = model.parseMaxQueueAgeMs(value)

    private fun formatQueueAgeSeconds(ageMs: Long): String {
        if (ageMs % 1_000L == 0L) return (ageMs / 1_000L).toString()
        return String.format(Locale.US, "%.3f", ageMs / 1_000.0).trimEnd('0').trimEnd('.')
    }

    private fun createAndStoreNodeId(): String {
        val bytes = ByteArray(6)
        SecureRandom().nextBytes(bytes)
        val generated = bytes.joinToString("") { "%02x".format(it) }
        getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE).edit()
            .putString(CitsBridgeService.PREF_NODE_ID, generated)
            .apply()
        return generated
    }

    private fun checkForAppUpdate() {
        val prefs = getSharedPreferences(CitsBridgeService.PREFS, MODE_PRIVATE)
        Thread {
            if (!prefs.getBoolean(CitsBridgeService.PREF_NOTIFY_APP_UPDATE, true)) return@Thread
            val update = runCatching { CodebergAppUpdateChecker().findUpdate(BuildConfig.VERSION_NAME) }.getOrNull()
                ?: return@Thread
            if (prefs.getString(PREF_LAST_NOTIFIED_UPDATE_TAG, null) == update.tag) return@Thread
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return@Thread
            val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(
                    UPDATE_CHANNEL_ID,
                    "App updates",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
            val releaseIntent = Intent(Intent.ACTION_VIEW, Uri.parse(update.releaseUrl))
            val pendingIntent = PendingIntent.getActivity(
                this,
                0,
                releaseIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = Notification.Builder(this, UPDATE_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("C-ITS to go ${update.version} is available")
                .setContentText("Tap to open the new Codeberg release.")
                .setStyle(Notification.BigTextStyle().bigText("A newer C-ITS to go release (${update.version}) is available on Codeberg. Tap to view the release and download the update."))
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()
            manager.notify(UPDATE_NOTIFICATION_ID, notification)
            prefs.edit().putString(PREF_LAST_NOTIFIED_UPDATE_TAG, update.tag).apply()
        }.start()
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun registerReceiverCompat(receiver: BroadcastReceiver, filter: IntentFilter) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(receiver, filter)
        }
    }

    companion object {
        private const val PREF_CONNECTION_MODE = "connectionMode"
        private const val PREF_INTERSECTION_SORT_MODE = "intersection_sort_mode"
        private const val PREF_STATION_TABLE_STATE = "station_table_state"
        private const val PREF_THEME_MODE = "theme_mode"
        private const val PREF_DISPLAY_ALWAYS_ON = "display_always_on"
        private const val PREF_MAP_STATION_TIMEOUT_S = "map_station_timeout_s"
        private const val PREF_MAP_HISTORY_SHOWN = "map_history_shown"
        private const val PREF_MAP_HISTORY_DAYS = "map_history_days"
        private const val PREF_AUTO_CONNECT_ON_PLUGIN = "auto_connect_on_plugin"
        private const val PREF_AUTO_RECORD_ON_PLUGIN = "auto_record_on_plugin"
        private const val PREF_AUTO_RECORD_FOLDER = "auto_record_folder_tree_uri"
        private const val PREF_VEHICLE_LENGTH_DM_PREFIX = "vehicle_length_dm_"
        private const val PREF_VEHICLE_WIDTH_DM_PREFIX = "vehicle_width_dm_"
        private const val PREF_VEHICLE_TRAILER_PREFIX = "vehicle_trailer_"
        private const val INTERSECTION_LOCATION_MIN_TIME_MS = 500L
        private const val TX_SHAKE_THRESHOLD_G = 2.7f
        private const val TX_SHAKE_COOLDOWN_MS = 1_200L
        private const val EXTRA_USB_REQUEST = "uiUsbRequest"
        private const val ESPRESSIF_USB_VENDOR_ID = 0x303a
        private const val ESPRESSIF_USB_JTAG_SERIAL_PRODUCT_ID = 0x1001
        private const val PREF_LAST_NOTIFIED_UPDATE_TAG = "last_notified_app_update_tag"
        private const val UPDATE_CHANNEL_ID = "app_updates"
        private const val UPDATE_NOTIFICATION_ID = 4102
    }
}
