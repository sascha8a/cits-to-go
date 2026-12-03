package org.opentrafficmap.citstogo

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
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
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import java.util.logging.Logger
import kotlin.math.sqrt
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.opentrafficmap.citstogo.pcap.AutoRecording
import org.opentrafficmap.citstogo.transport.ConnectionDiagnostics
import org.opentrafficmap.citstogo.transport.ConnectionMode
import org.opentrafficmap.citstogo.ui.BluetoothAction
import org.opentrafficmap.citstogo.ui.CitsRoute
import org.opentrafficmap.citstogo.ui.settings.EnrollmentViewModel
import org.opentrafficmap.citstogo.ui.flashing.FirmwareViewModel
import org.opentrafficmap.citstogo.ui.logs.LogsViewModel
import org.opentrafficmap.citstogo.ui.MainScreenPlatform
import org.opentrafficmap.citstogo.ui.CitsScreenModels
import org.opentrafficmap.citstogo.ui.ShellViewModel
import org.opentrafficmap.citstogo.ui.cam.CamDraft
import org.opentrafficmap.citstogo.ui.cam.CamViewModel
import org.opentrafficmap.citstogo.ui.home.ConnectionViewModel
import org.opentrafficmap.citstogo.ui.intersection.IntersectionViewModel
import org.opentrafficmap.citstogo.ui.map.MapViewModel
import org.opentrafficmap.citstogo.ui.pipeline.PipelineViewModel
import org.opentrafficmap.citstogo.ui.settings.SettingsViewModel
import org.opentrafficmap.citstogo.ui.stations.StationsViewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import org.opentrafficmap.citstogo.ui.UsbAction
import org.opentrafficmap.citstogo.ui.UsbPermissionViewModel
import org.opentrafficmap.citstogo.util.parcelableExtra
import org.opentrafficmap.citstogo.ui.DevicePosition

class MainActivity : ComponentActivity(), SensorEventListener, MainScreenPlatform {
    private val app get() = application as CitsApplication
    private val enrollment: EnrollmentViewModel by viewModels()
    private val firmware: FirmwareViewModel by viewModels()
    private val logs: LogsViewModel by viewModels()
    private val usbGrants: UsbPermissionViewModel by viewModels()
    private val pipeline: PipelineViewModel by viewModels { PipelineViewModel.factory(app.sessions) }
    private val shell: ShellViewModel by viewModels {
        viewModelFactory { initializer { ShellViewModel(app.sessions, app.uiPreferences, app.statusMessages) } }
    }
    private val connection: ConnectionViewModel by viewModels {
        viewModelFactory { initializer { ConnectionViewModel(app.sessions, app.uiPreferences, app.statusMessages) } }
    }
    private val stations: StationsViewModel by viewModels {
        viewModelFactory { initializer { StationsViewModel(app.sessions, app.uiPreferences) } }
    }
    private val cam: CamViewModel by viewModels {
        viewModelFactory {
            initializer { CamViewModel(app.sessions, app.uiPreferences, app.statusMessages, CamDraft.from(app.settings.cam())) }
        }
    }
    private val intersection: IntersectionViewModel by viewModels {
        viewModelFactory {
            initializer { IntersectionViewModel(app.sessions, app.uiPreferences, app.devicePosition, app.statusMessages) }
        }
    }
    private val map: MapViewModel by viewModels {
        viewModelFactory { initializer { MapViewModel(app.sessions, app.uiPreferences, app.devicePosition) } }
    }
    private val settingsModel: SettingsViewModel by viewModels {
        viewModelFactory { initializer { SettingsViewModel(app.uiPreferences, app.statusMessages) } }
    }
    private val messages get() = app.statusMessages
    private val usbManager by lazy { getSystemService(UsbManager::class.java) }
    private val locationManager by lazy { getSystemService(LocationManager::class.java) }
    private val sensorManager by lazy { getSystemService(SensorManager::class.java) }
    private val logger = Logger.getLogger("org.opentrafficmap.citstogo.Activity")
    private val usbReserved get() = firmware.usbReserved || enrollment.state.value.busy ||
        connection.permissions.usbDeviceName != null

    private var positionPageActive = false
    private var positionPermissionOffered = false
    private var positionUpdatesRegistered = false
    private val positionListener = LocationListener(::publishPosition)

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val granted = grants.values.any { it }
        if (connection.permissions.finishLocation()) cam.onLocationPermissionResult(granted)
        if (positionPageActive) {
            if (!granted) messages.show("Location permission denied; position marker disabled")
            else if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) startPositionUpdates()
        }
    }

    private val bluetoothPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val action = connection.permissions.finishBluetooth() ?: return@registerForActivityResult
        val granted = grants.isNotEmpty() && grants.values.all { it }
        completeBluetoothPermission(action, granted)
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) app.updateNotifier.check() }

    private val createRecordingLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result -> handleDocument(result) { connection.record(it.toString()) } }

    private val openReplayLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result -> handleDocument(result) { connection.replay(it.toString()) } }

    private val openFirmwareLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result -> handleDocument(result, firmware::selectCustomFirmware) }

    private val recordingFolderLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result -> handleDocument(result) { settingsModel.setAutoRecordFolder(it.toString()) } }

    private fun onUsbPermissionResult(result: UsbPermissionViewModel.Result) {
        val expected = connection.permissions.usbDeviceName
        val device = result.device
        if (device != null && device.deviceName != expected) {
            // A mismatched or detached receiver cannot inherit the original action.
            usbGrants.clear()
            connection.permissions.finishUsb(result.requestId, null)?.let {
                cancelUsbAction(it, "USB permission returned for a different receiver")
            }
            return
        }
        val action = connection.permissions.finishUsb(result.requestId, device?.deviceName)
        usbGrants.clear()
        if (action == null) return
        refreshDevices()
        if (device == null || !result.granted || !usbManager.hasPermission(device)) {
            cancelUsbAction(action, "USB permission denied")
            return
        }
        connection.selectDevice(device.deviceName)
        when (action) {
            UsbAction.Flash -> firmware.permissionGranted(device)?.let(::requestFlashPermission)
            UsbAction.Enroll -> enrollment.enroll(device)
            is UsbAction.Capture -> connection.startCapture(ConnectionMode.USB, device.deviceName, action.autoRecord)
        }
    }

    private val usbDeviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != UsbManager.ACTION_USB_DEVICE_ATTACHED &&
                intent.action != UsbManager.ACTION_USB_DEVICE_DETACHED
            ) return
            if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED) {
                val device = intent.parcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                device?.deviceName?.let(::onUsbDetached)
            }
            refreshDevices()
            firmware.deviceChanged(connectedEsp32())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registerReceiverCompat(usbDeviceReceiver, IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        })
        refreshDevices()
        if (savedInstanceState == null) {
            requestNotificationPermission()
            app.updateNotifier.check()
            handlePlugInLaunch(intent)
        }
        firmware.deviceChanged(connectedEsp32())
        observePlatformState()
        // Built here, not inside composition, so every ViewModel exists while the Activity does.
        val models = CitsScreenModels(
            shell, connection, stations, cam, intersection, map, settingsModel, enrollment, firmware, logs, pipeline,
        )
        setContent { CitsRoute(models, this) }
    }

    private fun observePlatformState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { shell.keepScreenOn.collect(::applyKeepScreenOn) }
                launch {
                    connection.receiverBusy.collect { active ->
                        if (!active) firmware.receiverStopped(connectedEsp32())?.let(::requestFlashPermission)
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                launch { usbGrants.result.collect { it?.let(::onUsbPermissionResult) } }
                if (positionPageActive) startOrRequestPosition()
                try {
                    shell.chrome.map { it.txApproved }.distinctUntilChanged().collect { approved ->
                        if (approved) sensorManager.unregisterListener(this@MainActivity)
                        else startShakeDetection()
                    }
                } finally {
                    sensorManager.unregisterListener(this@MainActivity)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshDevices()
        connection.resumeCapture()
        settingsModel.setBatteryOptimizationIgnored(
            runCatching { getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName) }
                .getOrDefault(true),
        )
    }

    override fun onPause() {
        stopPositionUpdates()
        super.onPause()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(usbDeviceReceiver) }
        super.onDestroy()
    }

    override fun refreshDevices() {
        val devices = usbManager.deviceList.values.sortedWith(
            compareByDescending<UsbDevice> { AutoRecording.isReceiver(it.vendorId) }.thenBy { it.deviceName },
        )
        connection.permissions.usbDeviceName?.takeIf { name -> devices.none { it.deviceName == name } }?.let(::onUsbDetached)
        connection.updateDevices(devices)
        logger.fine("USB inventory: count=${devices.size} selected=${connection.selectedDevice?.deviceName}")
        devices.forEach { logger.fine(ConnectionDiagnostics.usb(it, usbManager)) }
    }

    override fun requestCapture() {
        if (usbReserved) return
        when (connection.selectedTransport) {
            ConnectionMode.BLUETOOTH -> requestBluetoothPermission(BluetoothAction.Capture)
            ConnectionMode.USB -> requestUsbCapture()
        }
    }

    private fun handlePlugInLaunch(intent: Intent?) {
        if (intent?.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return
        val device = intent.parcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE) ?: return
        val plan = connection.planPlugInCapture(device.vendorId, usbReserved)
        if (plan.startConnection) {
            connection.selectDevice(device.deviceName)
            requestUsbCapture(plan.record)
        }
    }

    private fun requestUsbCapture(autoRecord: Boolean? = null) {
        refreshDevices()
        val device = connection.selectedDevice
        if (device == null || usbManager.hasPermission(device)) {
            connection.startCapture(ConnectionMode.USB, device?.deviceName, autoRecord)
        } else if (requestUsbPermission(device, UsbAction.Capture(autoRecord))) {
            messages.show("Requesting USB permission")
        }
    }

    override fun requestBluetoothEnrollment() {
        if (usbReserved) return
        if (connection.isReceiverBusy) {
            enrollment.fail("Stop the active connection before enrollment.")
        } else {
            requestBluetoothPermission(BluetoothAction.Enroll)
        }
    }

    private fun requestBluetoothPermission(action: BluetoothAction) {
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) {
            completeBluetoothPermission(action, granted = true)
        } else if (connection.permissions.awaitBluetooth(action)) {
            if (action == BluetoothAction.Enroll) enrollment.awaitBluetooth()
            else messages.show("Requesting Bluetooth permission")
            bluetoothPermissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun completeBluetoothPermission(action: BluetoothAction, granted: Boolean) {
        when (action) {
            BluetoothAction.Capture -> {
                if (!granted) messages.show("Bluetooth permission denied")
                else if (!usbReserved) connection.startCapture(ConnectionMode.BLUETOOTH)
            }
            BluetoothAction.Enroll -> {
                if (!granted) enrollment.fail("Bluetooth permission was denied. Allow it in Android settings and retry.")
                else if (connection.isReceiverBusy || firmware.usbReserved) enrollment.fail("Stop the active connection before enrollment.")
                else requestEnrollmentUsb()
            }
        }
    }

    private fun requestEnrollmentUsb() {
        val device = connection.selectedDevice
        when {
            device == null -> enrollment.fail("Connect CITS-to-go by USB, then try again.")
            !isEsp32(device) -> enrollment.fail("Select the connected CITS-to-go USB device, then try again.")
            usbManager.hasPermission(device) -> enrollment.enroll(device)
            requestUsbPermission(device, UsbAction.Enroll) -> enrollment.awaitUsb()
        }
    }

    private fun requestUsbPermission(device: UsbDevice, action: UsbAction): Boolean {
        val request = connection.permissions.awaitUsb(device.deviceName, action)
        if (request == null) {
            cancelUsbAction(action, "Another USB request is pending")
            return false
        }
        return try {
            usbGrants.request(device, request)
            true
        } catch (e: RuntimeException) {
            connection.permissions.finishUsb(request, device.deviceName)
            cancelUsbAction(action, e.message ?: "Could not request USB permission")
            false
        }
    }

    private fun onUsbDetached(deviceName: String) {
        val action = connection.permissions.usbDetached(deviceName) ?: return
        usbGrants.clear()
        cancelUsbAction(action, "USB receiver disconnected")
    }

    private fun cancelUsbAction(action: UsbAction, reason: String) {
        when (action) {
            UsbAction.Flash -> firmware.permissionFailed(reason)
            UsbAction.Enroll -> enrollment.fail(reason)
            is UsbAction.Capture -> messages.show(reason)
        }
    }

    override fun requestFirmwareFlash() {
        if (!usbReserved) firmware.requestFlash(connectedEsp32())?.let(::requestFlashPermission)
    }

    override fun refreshFirmwareDevice() {
        refreshDevices()
        firmware.deviceChanged(connectedEsp32())
    }

    private fun requestFlashPermission(device: UsbDevice) {
        requestUsbPermission(device, UsbAction.Flash)
    }

    private fun connectedEsp32() = usbManager.deviceList.values
        .filter(::isEsp32).minByOrNull { it.deviceName }

    private fun isEsp32(device: UsbDevice) =
        AutoRecording.isReceiver(device.vendorId) && device.productId == ESPRESSIF_USB_JTAG_SERIAL_PRODUCT_ID

    override fun chooseRecording() {
        createRecordingLauncher.launch(
            Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(AutoRecording.MIME_TYPE)
                .putExtra(Intent.EXTRA_TITLE, "cits-${System.currentTimeMillis()}.pcap")
                .addFlags(READ_WRITE_DOCUMENT_FLAGS),
        )
    }

    override fun chooseReplay() = openDocument(openReplayLauncher, AutoRecording.MIME_TYPE)

    override fun chooseCustomFirmware() = openDocument(openFirmwareLauncher, "application/octet-stream")

    private fun openDocument(launcher: ActivityResultLauncher<Intent>, mimeType: String) {
        launcher.launch(
            Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(mimeType)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),
        )
    }

    override fun chooseAutoRecordFolder() {
        recordingFolderLauncher.launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(READ_WRITE_DOCUMENT_FLAGS))
    }

    private fun handleDocument(result: ActivityResult, onSelected: (Uri) -> Unit) {
        if (result.resultCode != RESULT_OK) return
        val intent = result.data ?: return
        val uri = intent.data ?: return
        val read = intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0
        val write = intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0
        val flags = (if (read) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
            (if (write) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        if (flags != 0) runCatching { contentResolver.takePersistableUriPermission(uri, flags) }
        onSelected(uri)
    }

    override fun requestCam(enabled: Boolean) {
        if (!enabled) connection.permissions.cancelPendingCam()
        if (cam.requestCam(enabled, hasLocationPermission()) && connection.permissions.awaitLocation(forCam = true)) {
            launchLocationPermission()
        }
    }

    override fun revokeTxApproval() {
        connection.permissions.cancelPendingCam()
        shell.revokeTxApproval()
    }

    override fun positionPageChanged(active: Boolean) {
        positionPageActive = active
        if (!active) {
            positionPermissionOffered = false
            stopPositionUpdates()
        } else if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            startOrRequestPosition()
        }
    }

    private fun startOrRequestPosition() {
        if (hasLocationPermission()) {
            startPositionUpdates()
        } else if (!positionPermissionOffered) {
            positionPermissionOffered = true
            if (connection.permissions.awaitLocation(forCam = false)) launchLocationPermission()
        }
    }

    private fun launchLocationPermission() {
        locationPermissionLauncher.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
    }

    private fun hasLocationPermission() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun startPositionUpdates() {
        if (!hasLocationPermission() || positionUpdatesRegistered) return
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try {
                locationManager.getLastKnownLocation(provider)?.let(::publishPosition)
                if (locationManager.isProviderEnabled(provider)) {
                    locationManager.requestLocationUpdates(provider, 500L, 0f, positionListener, Looper.getMainLooper())
                    positionUpdatesRegistered = true
                }
            } catch (e: SecurityException) {
                messages.show("Location unavailable: ${e.message}")
            } catch (e: IllegalArgumentException) {
                messages.show("Location unavailable: ${e.message}")
            }
        }
        if (!positionUpdatesRegistered) messages.show("Location provider disabled; position marker unavailable")
    }

    private fun stopPositionUpdates() {
        if (!positionUpdatesRegistered) return
        runCatching { locationManager.removeUpdates(positionListener) }
        positionUpdatesRegistered = false
    }

    private fun publishPosition(location: Location) = app.devicePosition.update(DevicePosition.from(location))

    private fun startShakeDetection() {
        val sensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (sensor == null) messages.show("Accelerometer unavailable; TX approval cannot be granted on this device")
        else sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER || event.values.size < 3) return
        val (x, y, z) = event.values
        val gForce = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
        shell.onShake(gForce, SystemClock.elapsedRealtime())
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun applyKeepScreenOn(enabled: Boolean) {
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (enabled) window.addFlags(flag) else window.clearFlags(flag)
    }

    override fun openBatteryOptimizationSettings() {
        val opened = runCatching {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }.recoverCatching {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.fromParts("package", packageName, null)))
        }.isSuccess
        messages.show(
            if (opened) "Pick ${getString(R.string.app_name)} in the list and choose Unrestricted."
            else "This phone has no battery settings to open.",
        )
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun registerReceiverCompat(receiver: BroadcastReceiver, filter: IntentFilter) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(receiver, filter)
        }
    }

    private companion object {
        const val ESPRESSIF_USB_JTAG_SERIAL_PRODUCT_ID = 0x1001
        const val READ_WRITE_DOCUMENT_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
    }
}
