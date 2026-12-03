package org.opentrafficmap.citstogo.ui.flashing

import android.app.Application
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.opentrafficmap.citstogo.*
import org.opentrafficmap.citstogo.transport.UsbCdcSerial
import org.opentrafficmap.citstogo.data.SessionCommand
import org.opentrafficmap.citstogo.flashing.*
import org.opentrafficmap.citstogo.ui.ActivityLevel
import org.opentrafficmap.citstogo.ui.FirmwareFlashingPhase
import org.opentrafficmap.citstogo.ui.FirmwareFlashingState

/** Retains the selected image, stop/permission handoff and active I/O across Activity recreation. */
class FirmwareViewModel(app: Application) : AndroidViewModel(app) {
    private val sessions = (app as CitsApplication).sessions
    private val usbManager = app.getSystemService(UsbManager::class.java)
    private val contentResolver = app.contentResolver
    private val mutableState = MutableStateFlow(FirmwareFlashingState.initial(BuildConfig.VERSION_NAME))
    val state = mutableState.asStateFlow()
    private val messages = MutableStateFlow(emptyList<FirmwareFlashLogEntry>())
    val log = messages.asStateFlow()
    private var flashingState: FirmwareFlashingState
        get() = mutableState.value
        set(value) { mutableState.value = value }
    private var firmwareRelease: FirmwareRelease? = null
    private var customFirmwareUri: Uri? = null
    private var releaseLookupRunning = false
    private var attachedDevice: UsbDevice? = null
    private sealed interface UsbHandoff {
        val deviceName: String
        data class StoppingCapture(override val deviceName: String) : UsbHandoff
        data class AwaitingPermission(override val deviceName: String) : UsbHandoff
    }

    private var handoff: UsbHandoff? = null
    private var stopTimeout: Job? = null

    val usbReserved get() = handoff != null || state.value.busy

    private fun onMain(block: () -> Unit) { viewModelScope.launch { block() } }

    /** Returns the device needing a platform grant; otherwise the workflow continues internally. */
    fun requestFlash(device: UsbDevice?): UsbDevice? {
        if (usbReserved || firmwareRelease == null && customFirmwareUri == null) return null
        if (device == null) {
            logFlash(ActivityLevel.ERROR, "Cannot flash: no ESP32-C5 is connected.")
            deviceChanged(null)
            return null
        }
        val runtime = sessions.state.value.runtime
        if (runtime.receiverBusy) {
            handoff = UsbHandoff.StoppingCapture(device.deviceName)
            flashingState = flashingState.copy(message = "Stopping the receiver…", progress = 0f)
            if (runtime.source.active) sessions.dispatch(SessionCommand.Stop)
            stopTimeout = viewModelScope.launch {
                delay(5_000)
                handoff = null
                fail("Could not stop the receiver. Stop it on the Home page and retry.")
            }
            return null
        }
        if (usbManager.hasPermission(device)) {
            startFirmwareFlash(device)
            return null
        }
        handoff = UsbHandoff.AwaitingPermission(device.deviceName)
        flashingState = flashingState.copy(message = "Grant USB permission to continue flashing.")
        return device
    }

    fun receiverStopped(device: UsbDevice?): UsbDevice? {
        val expected = handoff as? UsbHandoff.StoppingCapture ?: return null
        if (sessions.state.value.runtime.receiverBusy) return null
        handoff = null
        stopTimeout?.cancel()
        if (device?.deviceName != expected.deviceName) {
            fail("Receiver disconnected before flashing.")
            return null
        }
        return requestFlash(device)
    }

    fun permissionGranted(device: UsbDevice): UsbDevice? {
        if (handoff != UsbHandoff.AwaitingPermission(device.deviceName)) return null
        handoff = null
        return requestFlash(device)
    }

    fun permissionFailed(reason: String) {
        if (handoff !is UsbHandoff.AwaitingPermission) return
        handoff = null
        fail(reason)
    }

    private fun fail(reason: String) {
        logFlash(ActivityLevel.ERROR, reason)
        flashingState = flashingState.copy(phase = FirmwareFlashingPhase.Error, message = reason)
    }

    fun selectFirmwareRelease(release: FirmwareRelease) {
        if (usbReserved || flashingState.customFirmware) return
        firmwareRelease = release
        flashingState = flashingState.copy(
            releaseTag = release.tag,
            firmwareName = release.firmwareName,
            customFirmware = false,
            phase = FirmwareFlashingPhase.WaitingForDevice,
            message = "Firmware release selected. Connect an ESP32-C5 over USB.",
            progress = 0f,
        )
        logFlash(
            ActivityLevel.INFO,
            "Selected release ${release.tag}: ${release.firmwareName} " +
                "(${formatFirmwareSize(release.firmwareSize)}).",
        )
        updateFlashingDeviceState()
    }

    fun loadReleaseList(force: Boolean = false) {
        if (usbReserved) return
        if (releaseLookupRunning || (!force && flashingState.availableReleases.isNotEmpty())) return
        releaseLookupRunning = true
        if (!force) firmwareRelease = null
        flashingState = flashingState.copy(
            phase = FirmwareFlashingPhase.LoadingRelease,
            message = "Loading the list of firmware releases…",
            progress = 0f,
        )
        logFlash(ActivityLevel.INFO, "Loading the list of Codeberg firmware releases…")
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                CodebergReleaseClient().listReleases { status ->
                    onMain { logFlash(ActivityLevel.INFO, status) }
                }
            }
                .onSuccess { releases ->
                    onMain {
                        releaseLookupRunning = false
                        if (firmwareRelease != null && releases.none { it.tag == firmwareRelease?.tag }) {
                            firmwareRelease = null
                        }
                        flashingState = flashingState.copy(availableReleases = releases)
                        logFlash(ActivityLevel.INFO, "Found ${releases.size} firmware release(s).")
                        if (customFirmwareUri != null) return@onMain
                        if (firmwareRelease == null) applyDefaultReleaseSelection(releases)
                    }
                }
                .onFailure { error ->
                    onMain {
                        releaseLookupRunning = false
                        logFlash(
                            ActivityLevel.ERROR,
                            "Release list failed: ${error.message ?: "unknown error"}",
                        )
                        if (customFirmwareUri != null) return@onMain
                        flashingState = flashingState.copy(
                            phase = FirmwareFlashingPhase.Error,
                            message = error.message ?: "Unable to load the Codeberg release list",
                        )
                    }
                }
        }
    }

    private fun applyDefaultReleaseSelection(releases: List<FirmwareRelease>) {
        val matching = releases.firstOrNull { it.tag.removePrefix("v") == BuildConfig.VERSION_NAME }
        val chosen = matching ?: releases.firstOrNull()
        if (chosen == null) {
            flashingState = flashingState.copy(
                phase = FirmwareFlashingPhase.Error,
                message = "No downloadable firmware release was found.",
            )
            return
        }
        if (matching == null) {
            logFlash(
                ActivityLevel.WARN,
                "No release matches app version ${BuildConfig.VERSION_NAME}; defaulting to ${chosen.tag}.",
            )
        }
        selectFirmwareRelease(chosen)
    }

    fun deviceChanged(device: UsbDevice?) {
        attachedDevice = device
        updateFlashingDeviceState()
    }

    private fun updateFlashingDeviceState() {
        if (usbReserved || (firmwareRelease == null && customFirmwareUri == null)) return
        val device = attachedDevice
        val previousDeviceName = flashingState.deviceName
        val sourceMessage = if (customFirmwareUri != null) {
            "Custom firmware selected. Connect an ESP32-C5 over USB."
        } else {
            "Firmware release selected. Connect an ESP32-C5 over USB."
        }
        val deviceName = device?.let { it.productName ?: it.deviceName }
        flashingState = if (device == null) {
            flashingState.copy(
                deviceName = null,
                phase = FirmwareFlashingPhase.WaitingForDevice,
                message = sourceMessage,
                progress = 0f,
            )
        } else {
            flashingState.copy(
                deviceName = deviceName,
                phase = FirmwareFlashingPhase.Ready,
                message = "ESP32-C5 USB interface detected. Pull the slider fully to flash.",
                progress = 0f,
            )
        }
        when {
            device == null && previousDeviceName != null ->
                logFlash(ActivityLevel.WARN, "ESP32-C5 disconnected. Reconnect it over USB.")
            device != null && previousDeviceName == null ->
                logFlash(ActivityLevel.INFO, "ESP32-C5 detected: $deviceName.")
            device != null && previousDeviceName != null && previousDeviceName != deviceName ->
                logFlash(ActivityLevel.INFO, "ESP32-C5 changed to: $deviceName.")
        }
    }

    private fun startFirmwareFlash(device: UsbDevice) {
        val customUri = customFirmwareUri
        val release = firmwareRelease
        if (customUri == null && release == null) return
        if (flashingState.busy) return
        stopTimeout?.cancel()
        flashingState = flashingState.copy(
            phase = FirmwareFlashingPhase.Downloading,
            message = if (customUri != null) {
                "Reading ${flashingState.firmwareName ?: "custom firmware"}…"
            } else {
                "Downloading and verifying ${release!!.firmwareName}…"
            },
            progress = 0f,
        )
        logFlash(
            ActivityLevel.INFO,
            if (customUri != null) {
                "Reading custom firmware file ${flashingState.firmwareName ?: "firmware.bin"}…"
            } else {
                "Preparing to download ${release!!.firmwareName}…"
            },
        )
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val firmware = if (customUri != null) {
                    contentResolver.openInputStream(customUri)?.use { input ->
                        FirmwareFileReader.read(input) { bytesRead ->
                            onMain {
                                logFlashProgress(
                                    "read",
                                    ActivityLevel.INFO,
                                    "Read ${formatFirmwareSize(bytesRead)} from the firmware file…",
                                )
                            }
                        }
                    } ?: throw java.io.IOException("Unable to open the custom firmware file")
                } else {
                    CodebergReleaseClient().downloadAndVerify(
                        release = release!!,
                        onProgress = { progress ->
                            val percent = (progress * 100).toInt().coerceIn(0, 100)
                            onMain {
                                flashingState = flashingState.copy(progress = progress * 0.2f)
                                logFlashProgress("download", ActivityLevel.INFO, "Downloading firmware — $percent%…")
                            }
                        },
                        onStatus = { status ->
                            onMain { logFlash(ActivityLevel.INFO, status) }
                        },
                    )
                }
                onMain {
                    flashingState = flashingState.copy(
                        phase = FirmwareFlashingPhase.Flashing,
                        message = "Flashing ESP32-C5. Keep the cable connected…",
                        progress = 0.2f,
                    )
                    logFlash(ActivityLevel.INFO, "Opening the USB serial interface…")
                }
                UsbCdcSerial(usbManager, device).use { serial ->
                    serial.open(115_200)
                    val transport = object : EspFlashTransport {
                        override fun write(data: ByteArray) = serial.writeAll(data, 10_000)
                        override fun read(buffer: ByteArray, timeoutMs: Int): Int = serial.read(buffer, timeoutMs)
                        override fun setControlLines(dtr: Boolean, rts: Boolean) = serial.setControlLines(dtr, rts)
                    }
                    Esp32RomFlasher(transport).flash(
                        firmware = firmware,
                        onProgress = { progress ->
                            val percent = (progress * 100).toInt().coerceIn(0, 100)
                            onMain {
                                flashingState = flashingState.copy(progress = 0.2f + progress * 0.8f)
                                logFlashProgress("write", ActivityLevel.INFO, "Writing firmware — $percent%…")
                            }
                        },
                        onStatus = { status ->
                            onMain { logFlash(ActivityLevel.INFO, status) }
                        },
                    )
                }
            }.onSuccess {
                onMain {
                    flashingState = flashingState.copy(
                        phase = FirmwareFlashingPhase.Complete,
                        message = "Firmware flashed and verified successfully. Restart the receiver from the Home page.",
                        progress = 1f,
                    )
                    logFlash(ActivityLevel.INFO, "Firmware flashed and verified successfully.")
                }
            }.onFailure { error ->
                onMain {
                    flashingState = flashingState.copy(
                        phase = FirmwareFlashingPhase.Error,
                        message = error.message ?: "Firmware flashing failed",
                    )
                    logFlash(ActivityLevel.ERROR, error.message ?: "Firmware flashing failed")
                }
            }
        }
    }

    fun selectCustomFirmware(uri: Uri) {
        if (usbReserved) return
        customFirmwareUri = uri
        val name = runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "firmware.bin"
        flashingState = flashingState.copy(
            releaseTag = null,
            firmwareName = name,
            customFirmware = true,
            phase = FirmwareFlashingPhase.WaitingForDevice,
            message = "Custom firmware selected. Connect an ESP32-C5 over USB.",
            progress = 0f,
        )
        logFlash(ActivityLevel.INFO, "Custom firmware selected: $name.")
        updateFlashingDeviceState()
    }

    fun useReleaseFirmware() {
        if (usbReserved) return
        customFirmwareUri = null
        flashingState = flashingState.copy(customFirmware = false)
        val release = firmwareRelease
        when {
            release != null -> selectFirmwareRelease(release)
            flashingState.availableReleases.isNotEmpty() ->
                applyDefaultReleaseSelection(flashingState.availableReleases)
            else -> loadReleaseList(force = true)
        }
    }

    private fun flashingTimestamp(): String =
        LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))

    private fun logFlash(level: ActivityLevel, message: String) {
        messages.value = FirmwareFlashLog.add(messages.value, flashingTimestamp(), level, message.trim())
    }

    private fun logFlashProgress(key: String, level: ActivityLevel, message: String) {
        messages.value = FirmwareFlashLog.addProgress(messages.value, flashingTimestamp(), key, level, message.trim())
    }

}
