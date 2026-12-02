package org.opentrafficmap.citstogo.ui

internal sealed interface UsbAction {
    data class Capture(val autoRecord: Boolean?) : UsbAction
    data object Enroll : UsbAction
    data object Flash : UsbAction
}

internal enum class BluetoothAction { Capture, Enroll }

/** The user intent behind a system prompt, retained while an Activity is recreated. */
internal class PermissionContinuations(initialRequestId: Long) {
    private data class UsbRequest(val id: Long, val device: String, val action: UsbAction)

    private var usb: UsbRequest? = null
    private var nextRequestId = initialRequestId
    private var bluetooth: BluetoothAction? = null
    private var locationPending = false
    private var camAfterLocationGrant = false

    val usbDeviceName: String? get() = usb?.device

    fun awaitUsb(device: String, action: UsbAction): Long? {
        if (usb != null) return null
        val request = UsbRequest(++nextRequestId, device, action)
        usb = request
        return request.id
    }

    fun finishUsb(id: Long, device: String?): UsbAction? {
        val request = usb ?: return null
        if (request.id != id || device != null && request.device != device) return null
        usb = null
        return request.action
    }

    fun usbDetached(device: String): UsbAction? {
        val request = usb ?: return null
        if (request.device != device) return null
        usb = null
        return request.action
    }

    fun awaitBluetooth(action: BluetoothAction): Boolean {
        if (bluetooth != null) return false
        bluetooth = action
        return true
    }

    fun finishBluetooth(): BluetoothAction? = bluetooth.also { bluetooth = null }

    fun awaitLocation(forCam: Boolean): Boolean {
        camAfterLocationGrant = camAfterLocationGrant || forCam
        if (locationPending) return false
        locationPending = true
        return true
    }

    fun finishLocation(): Boolean {
        locationPending = false
        return camAfterLocationGrant.also { camAfterLocationGrant = false }
    }

    fun cancelPendingCam() { camAfterLocationGrant = false }
}
