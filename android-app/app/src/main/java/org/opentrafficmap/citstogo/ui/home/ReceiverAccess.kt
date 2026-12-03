package org.opentrafficmap.citstogo.ui.home

import org.opentrafficmap.citstogo.pcap.AutoRecording
import org.opentrafficmap.citstogo.transport.ConnectionMode
import org.opentrafficmap.citstogo.transport.UsbSupport
import org.opentrafficmap.citstogo.ui.BluetoothAction
import org.opentrafficmap.citstogo.ui.PermissionContinuations
import org.opentrafficmap.citstogo.ui.UsbAction

/** What [ReceiverAccess] needs to know about a USB device. */
internal data class UsbDeviceInfo(val name: String, val vendorId: Int, val productId: Int, val hasPermission: Boolean) {
    /** A CITS-to-go receiver in its ESP32 USB-JTAG/serial mode, which enrollment and flashing need. */
    val isEsp32: Boolean get() = AutoRecording.isReceiver(vendorId) && productId == ESPRESSIF_USB_JTAG_SERIAL_PRODUCT_ID

    companion object {
        const val ESPRESSIF_USB_JTAG_SERIAL_PRODUCT_ID = UsbSupport.ESPRESSIF_USB_JTAG_SERIAL_PRODUCT_ID
    }
}

/**
 * Decides who may use the receiver and which system prompt comes next, for capture, Bluetooth enrollment and
 * firmware flashing. It keeps no state of its own: pending intents live in [permissions], which outlives the
 * Activity, and everything Android-specific goes through [platform]. [D] is the platform's device handle.
 */
internal class ReceiverAccess<D : Any>(
    private val permissions: PermissionContinuations,
    private val platform: Platform<D>,
) {
    interface Platform<D : Any> {
        fun info(device: D): UsbDeviceInfo
        val selectedDevice: D?
        val selectedTransport: ConnectionMode
        val receiverBusy: Boolean
        val flashReserved: Boolean
        val enrollmentBusy: Boolean
        fun refreshDevices()
        fun selectDevice(device: D)
        fun planPlugInCapture(vendorId: Int, usbReserved: Boolean): AutoRecording.Plan

        /** Shows the system USB prompt. May throw [RuntimeException]. */
        fun requestUsbPermission(device: D, requestId: Long)
        fun clearUsbGrant()
        fun missingBluetoothPermissions(): List<String>
        fun requestBluetoothPermissions(missing: List<String>)

        fun startCapture(mode: ConnectionMode, device: D?, autoRecord: Boolean?)
        fun startEnrollment(device: D)
        fun enrollmentWaiting(forUsb: Boolean)
        fun enrollmentFailed(reason: String)
        fun flashPermissionGranted(device: D)
        fun flashFailed(reason: String)
        /** A USB capture was asked for, but there is no receiver and the user picked no other device. */
        fun noReceiverFound()
        fun show(message: String)
    }

    /** Flashing, enrollment or a pending USB prompt holds the receiver; capture and new requests must wait. */
    val usbReserved: Boolean
        get() = platform.flashReserved || platform.enrollmentBusy || permissions.usbDeviceName != null

    fun requestCapture() {
        if (usbReserved) return
        when (platform.selectedTransport) {
            ConnectionMode.BLUETOOTH -> requestBluetoothPermission(BluetoothAction.Capture)
            ConnectionMode.USB -> requestUsbCapture()
        }
    }

    /** The app was opened by plugging in [device]; connect and record if the settings ask for it. */
    fun onPlugInLaunch(device: D) {
        val plan = platform.planPlugInCapture(platform.info(device).vendorId, usbReserved)
        if (plan.startConnection) {
            platform.selectDevice(device)
            requestUsbCapture(plan.record)
        }
    }

    fun requestBluetoothEnrollment() {
        if (usbReserved) return
        if (platform.receiverBusy) platform.enrollmentFailed(STOP_CONNECTION)
        else requestBluetoothPermission(BluetoothAction.Enroll)
    }

    fun onBluetoothPermissionResult(granted: Boolean) {
        val action = permissions.finishBluetooth() ?: return
        completeBluetoothPermission(action, granted)
    }

    /** Asks for USB permission on behalf of [action]. Returns false, after cancelling [action], if it cannot. */
    fun requestUsbPermission(device: D, action: UsbAction): Boolean {
        val name = platform.info(device).name
        val request = permissions.awaitUsb(name, action)
        if (request == null) {
            cancel(action, "Another USB request is pending")
            return false
        }
        return try {
            platform.requestUsbPermission(device, request)
            true
        } catch (e: RuntimeException) {
            permissions.finishUsb(request, name)
            cancel(action, e.message ?: "Could not request USB permission")
            false
        }
    }

    /** [granted] is the system's answer; the device's current permission is checked again. */
    fun onUsbPermissionResult(requestId: Long, device: D?, granted: Boolean) {
        val name = device?.let { platform.info(it).name }
        if (device != null && name != permissions.usbDeviceName) {
            // A mismatched or detached receiver cannot inherit the original action.
            platform.clearUsbGrant()
            permissions.finishUsb(requestId, null)?.let { cancel(it, "USB permission returned for a different receiver") }
            return
        }
        val action = permissions.finishUsb(requestId, name)
        platform.clearUsbGrant()
        if (action == null) return
        platform.refreshDevices()
        if (device == null || !granted || !platform.info(device).hasPermission) {
            cancel(action, "USB permission denied")
            return
        }
        platform.selectDevice(device)
        when (action) {
            UsbAction.Flash -> platform.flashPermissionGranted(device)
            UsbAction.Enroll -> platform.startEnrollment(device)
            is UsbAction.Capture -> platform.startCapture(ConnectionMode.USB, device, action.autoRecord)
        }
    }

    /** Cancels a pending USB request whose device is no longer among [attached]. */
    fun onDevicesListed(attached: Collection<String>) {
        permissions.usbDeviceName?.takeIf { it !in attached }?.let(::onUsbDetached)
    }

    fun onUsbDetached(deviceName: String) {
        val action = permissions.usbDetached(deviceName) ?: return
        platform.clearUsbGrant()
        cancel(action, "USB receiver disconnected")
    }

    private fun requestUsbCapture(autoRecord: Boolean? = null) {
        platform.refreshDevices()
        val device = platform.selectedDevice
        if (device == null) {
            platform.noReceiverFound()
        } else if (platform.info(device).hasPermission) {
            platform.startCapture(ConnectionMode.USB, device, autoRecord)
        } else if (requestUsbPermission(device, UsbAction.Capture(autoRecord))) {
            platform.show("Requesting USB permission")
        }
    }

    private fun requestBluetoothPermission(action: BluetoothAction) {
        val missing = platform.missingBluetoothPermissions()
        if (missing.isEmpty()) {
            completeBluetoothPermission(action, granted = true)
        } else if (permissions.awaitBluetooth(action)) {
            if (action == BluetoothAction.Enroll) platform.enrollmentWaiting(forUsb = false)
            else platform.show("Requesting Bluetooth permission")
            platform.requestBluetoothPermissions(missing)
        }
    }

    private fun completeBluetoothPermission(action: BluetoothAction, granted: Boolean) {
        when (action) {
            BluetoothAction.Capture -> {
                if (!granted) platform.show("Bluetooth permission denied")
                else if (!usbReserved) platform.startCapture(ConnectionMode.BLUETOOTH, null, null)
            }
            BluetoothAction.Enroll -> when {
                !granted -> platform.enrollmentFailed("Bluetooth permission was denied. Allow it in Android settings and retry.")
                platform.receiverBusy || platform.flashReserved -> platform.enrollmentFailed(STOP_CONNECTION)
                else -> requestEnrollmentUsb()
            }
        }
    }

    private fun requestEnrollmentUsb() {
        val device = platform.selectedDevice
        val info = device?.let(platform::info)
        when {
            device == null || info == null -> platform.enrollmentFailed("Connect CITS-to-go by USB, then try again.")
            !info.isEsp32 -> platform.enrollmentFailed("Select the connected CITS-to-go USB device, then try again.")
            info.hasPermission -> platform.startEnrollment(device)
            requestUsbPermission(device, UsbAction.Enroll) -> platform.enrollmentWaiting(forUsb = true)
        }
    }

    private fun cancel(action: UsbAction, reason: String) {
        when (action) {
            UsbAction.Flash -> platform.flashFailed(reason)
            UsbAction.Enroll -> platform.enrollmentFailed(reason)
            is UsbAction.Capture -> platform.show(reason)
        }
    }

    private companion object {
        const val STOP_CONNECTION = "Stop the active connection before enrollment."
    }
}
