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
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.util.logging.Logger
import kotlin.math.sqrt
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.opentrafficmap.citstogo.pcap.AutoRecording
import org.opentrafficmap.citstogo.transport.ConnectionDiagnostics
import org.opentrafficmap.citstogo.transport.ConnectionMode
import org.opentrafficmap.citstogo.ui.CitsRoute
import org.opentrafficmap.citstogo.ui.CitsScreenModels
import org.opentrafficmap.citstogo.ui.DevicePosition
import org.opentrafficmap.citstogo.ui.MainScreenPlatform
import org.opentrafficmap.citstogo.ui.ShellViewModel
import org.opentrafficmap.citstogo.ui.UsbAction
import org.opentrafficmap.citstogo.ui.UsbPermissionViewModel
import org.opentrafficmap.citstogo.ui.cam.CamDraft
import org.opentrafficmap.citstogo.ui.cam.CamViewModel
import org.opentrafficmap.citstogo.ui.flashing.FirmwareViewModel
import org.opentrafficmap.citstogo.ui.home.ConnectionViewModel
import org.opentrafficmap.citstogo.ui.home.ReceiverAccess
import org.opentrafficmap.citstogo.ui.home.UsbDeviceInfo
import org.opentrafficmap.citstogo.ui.home.UsbDeviceOption
import org.opentrafficmap.citstogo.ui.intersection.IntersectionViewModel
import org.opentrafficmap.citstogo.ui.logs.LogsViewModel
import org.opentrafficmap.citstogo.ui.map.MapViewModel
import org.opentrafficmap.citstogo.ui.pipeline.PipelineViewModel
import org.opentrafficmap.citstogo.ui.settings.EnrollmentViewModel
import org.opentrafficmap.citstogo.ui.settings.SettingsViewModel
import org.opentrafficmap.citstogo.ui.stations.StationsViewModel
import org.opentrafficmap.citstogo.util.parcelableExtra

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
    private val usbReserved get() = receiverAccess.usbReserved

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
        receiverAccess.onBluetoothPermissionResult(granted = grants.isNotEmpty() && grants.values.all { it })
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

    /** Carries out [ReceiverAccess]'s decisions with Android calls and the Activity's ViewModels. */
    private val receiverPlatform: ReceiverAccess.Platform<UsbDevice> = object : ReceiverAccess.Platform<UsbDevice> {
        override fun info(device: UsbDevice) =
            UsbDeviceInfo(device.deviceName, device.vendorId, device.productId, usbManager.hasPermission(device))
        override val selectedDevice get() = connection.selectedDeviceName?.let { usbManager.deviceList[it] }
        override val selectedTransport get() = connection.selectedTransport
        override val receiverBusy get() = connection.isReceiverBusy
        override val flashReserved get() = firmware.usbReserved
        override val enrollmentBusy get() = enrollment.state.value.busy
        override fun refreshDevices() = this@MainActivity.refreshDevices()
        override fun selectDevice(device: UsbDevice) = connection.selectDevice(device.deviceName)
        override fun planPlugInCapture(vendorId: Int, usbReserved: Boolean) = connection.planPlugInCapture(vendorId, usbReserved)
        override fun requestUsbPermission(device: UsbDevice, requestId: Long) = usbGrants.request(device, requestId)
        override fun clearUsbGrant() = usbGrants.clear()
        override fun missingBluetoothPermissions(): List<String> {
            val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                listOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            return permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        }
        override fun requestBluetoothPermissions(missing: List<String>) = bluetoothPermissionLauncher.launch(missing.toTypedArray())
        override fun startCapture(mode: ConnectionMode, device: UsbDevice?, autoRecord: Boolean?) =
            connection.startCapture(mode, device?.deviceName, autoRecord)
        override fun startEnrollment(device: UsbDevice) = enrollment.enroll(device)
        override fun enrollmentWaiting(forUsb: Boolean) = if (forUsb) enrollment.awaitUsb() else enrollment.awaitBluetooth()
        override fun enrollmentFailed(reason: String) = enrollment.fail(reason)
        override fun flashPermissionGranted(device: UsbDevice) {
            firmware.permissionGranted(device)?.let(::requestFlashPermission)
        }
        override fun flashFailed(reason: String) = firmware.permissionFailed(reason)
        override fun noReceiverFound() = messages.show(getString(R.string.usb_no_receiver))
        override fun show(message: String) = messages.show(message)
    }
    private val receiverAccess: ReceiverAccess<UsbDevice> by lazy { ReceiverAccess(connection.permissions, receiverPlatform) }

    private val usbDeviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != UsbManager.ACTION_USB_DEVICE_ATTACHED &&
                intent.action != UsbManager.ACTION_USB_DEVICE_DETACHED
            ) return
            if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED) {
                val device = intent.parcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                device?.deviceName?.let(receiverAccess::onUsbDetached)
            }
            refreshDevices()
            publishFirmwareDevices()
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
        publishFirmwareDevices()
        observePlatformState()
        // Built here, not inside composition, so every ViewModel exists while the Activity does.
        val models = CitsScreenModels(
            shell, connection, stations, cam, intersection, map, settingsModel, enrollment, firmware, logs, pipeline,
        )
        setContent { CitsRoute(models, this) }
    }

    /** The Activity is single-task, so later plug-ins arrive here instead of in a new instance. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        refreshDevices()
        publishFirmwareDevices()
        handlePlugInLaunch(intent)
    }

    private fun observePlatformState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { shell.keepScreenOn.collect(::applyKeepScreenOn) }
                launch {
                    connection.receiverBusy.collect { active ->
                        if (!active) firmware.receiverStopped()?.let(::requestFlashPermission)
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                launch {
                    usbGrants.result.collect { result ->
                        result?.let { receiverAccess.onUsbPermissionResult(it.requestId, it.device, it.granted) }
                    }
                }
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
        val devices = usbManager.deviceList.values.sortedBy { it.deviceName }
        receiverAccess.onDevicesListed(devices.map { it.deviceName })
        connection.updateDevices(devices.map(::deviceOption))
        logger.fine("USB inventory: count=${devices.size} selected=${connection.selectedDeviceName}")
        devices.forEach { logger.fine(ConnectionDiagnostics.usb(it, usbManager)) }
    }

    private fun deviceOption(device: UsbDevice) = UsbDeviceOption(
        name = device.deviceName,
        vendorId = device.vendorId,
        productId = device.productId,
        label = listOfNotNull(device.manufacturerName, device.productName).joinToString(" ").ifBlank { device.deviceName },
        hasPermission = usbManager.hasPermission(device),
    )

    override fun requestCapture() = receiverAccess.requestCapture()

    override fun requestBluetoothEnrollment() = receiverAccess.requestBluetoothEnrollment()

    private fun handlePlugInLaunch(intent: Intent?) {
        if (intent?.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return
        // Any app can send this intent to the exported Activity; only a device that is really attached counts.
        intent.parcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
            ?.takeIf { usbManager.deviceList.containsKey(it.deviceName) }
            ?.let(receiverAccess::onPlugInLaunch)
    }

    override fun requestFirmwareFlash() {
        if (!usbReserved) firmware.requestFlash()?.let(::requestFlashPermission)
    }

    override fun refreshFirmwareDevice() {
        refreshDevices()
        publishFirmwareDevices()
    }

    private fun requestFlashPermission(device: UsbDevice) {
        receiverAccess.requestUsbPermission(device, UsbAction.Flash)
    }

    /** Every attached device the flasher can write to. The user chooses between them; none is picked silently. */
    private fun publishFirmwareDevices() {
        val devices = usbManager.deviceList.values
            .filter { receiverPlatform.info(it).isEsp32 }
            .sortedBy { it.deviceName }
        firmware.deviceChanged(devices, devices.associate { it.deviceName to flashDeviceLabel(it) })
    }

    /** Identical boards share a product name, so the label adds the USB path and, when readable, the serial. */
    private fun flashDeviceLabel(device: UsbDevice): String {
        val serial = if (usbManager.hasPermission(device)) runCatching { device.serialNumber }.getOrNull() else null
        return listOfNotNull(
            device.productName ?: "ESP32-C5",
            device.deviceName,
            serial?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
    }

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
        const val READ_WRITE_DOCUMENT_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
    }
}
