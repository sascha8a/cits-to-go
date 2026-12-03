package org.opentrafficmap.citstogo.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentrafficmap.citstogo.pcap.AutoRecording
import org.opentrafficmap.citstogo.transport.ConnectionMode
import org.opentrafficmap.citstogo.ui.PermissionContinuations
import org.opentrafficmap.citstogo.ui.UsbAction

class ReceiverAccessTest {
    private val espressif = AutoRecording.RECEIVER_VENDOR_ID
    private val receiver = UsbDeviceInfo("/dev/bus/usb/001/002", espressif, UsbDeviceInfo.ESPRESSIF_USB_JTAG_SERIAL_PRODUCT_ID, false)
    private val other = UsbDeviceInfo("/dev/bus/usb/001/003", espressif, UsbDeviceInfo.ESPRESSIF_USB_JTAG_SERIAL_PRODUCT_ID, false)

    private val platform = FakePlatform()
    private val access = ReceiverAccess(PermissionContinuations(0L), platform)

    @Test
    fun usbCaptureWithoutPermissionAsksAndStartsOnGrant() {
        platform.selectedDevice = receiver
        access.requestCapture()

        val request = platform.usbRequests.single()
        assertTrue("a pending prompt reserves the receiver", access.usbReserved)
        platform.permitted += receiver.name
        access.onUsbPermissionResult(request.second, receiver, granted = true)

        assertEquals(listOf("capture USB ${receiver.name}"), platform.started)
        assertFalse(access.usbReserved)
    }

    @Test
    fun deniedPermissionCancelsWithAReason() {
        platform.selectedDevice = receiver
        access.requestCapture()
        access.onUsbPermissionResult(platform.usbRequests.single().second, receiver, granted = false)

        assertTrue(platform.started.isEmpty())
        assertEquals("USB permission denied", platform.messages.last())
    }

    @Test
    fun resultForADifferentReceiverCancelsTheAction() {
        platform.selectedDevice = receiver
        access.requestCapture()
        platform.permitted += other.name
        access.onUsbPermissionResult(platform.usbRequests.single().second, other, granted = true)

        assertTrue(platform.started.isEmpty())
        assertEquals("USB permission returned for a different receiver", platform.messages.last())
        assertFalse(access.usbReserved)
    }

    @Test
    fun detachingTheReceiverCancelsAPendingRequest() {
        platform.selectedDevice = receiver
        access.requestCapture()
        access.onDevicesListed(listOf(other.name))

        assertEquals("USB receiver disconnected", platform.messages.last())
        assertFalse(access.usbReserved)
    }

    @Test
    fun aSecondUsbRequestWhileOneIsPendingIsRejected() {
        platform.selectedDevice = receiver
        access.requestCapture()

        assertFalse(access.requestUsbPermission(other, UsbAction.Flash))
        assertEquals("Another USB request is pending", platform.flashFailures.single())
        assertEquals(1, platform.usbRequests.size)
    }

    @Test
    fun failingToShowThePromptReleasesTheReservation() {
        platform.selectedDevice = receiver
        platform.usbPromptError = IllegalStateException("No USB service")
        access.requestCapture()

        assertEquals("No USB service", platform.messages.last())
        assertFalse(access.usbReserved)
    }

    @Test
    fun enrollmentNeedsAnIdleReceiverAndAnEsp32() {
        platform.receiverBusy = true
        access.requestBluetoothEnrollment()
        assertEquals("Stop the active connection before enrollment.", platform.enrollmentFailures.last())

        platform.receiverBusy = false
        platform.selectedDevice = receiver.copy(productId = 0x0001)
        access.requestBluetoothEnrollment()
        assertEquals("Select the connected CITS-to-go USB device, then try again.", platform.enrollmentFailures.last())

        platform.selectedDevice = receiver.copy(hasPermission = true)
        access.requestBluetoothEnrollment()
        assertEquals(listOf("enroll ${receiver.name}"), platform.started)
    }

    @Test
    fun usbCaptureWithoutASelectedDeviceStartsNothing() {
        access.requestCapture()

        assertEquals(1, platform.noReceiverNotices)
        assertTrue(platform.started.isEmpty())
        assertTrue(platform.usbRequests.isEmpty())
        assertFalse(access.usbReserved)
    }

    @Test
    fun bluetoothCaptureWaitsForThePermissionPrompt() {
        platform.selectedTransport = ConnectionMode.BLUETOOTH
        platform.missingBluetooth = listOf("BLUETOOTH_CONNECT")
        access.requestCapture()
        access.requestCapture()

        assertEquals("one prompt at a time", 1, platform.bluetoothRequests)
        access.onBluetoothPermissionResult(granted = true)
        assertEquals(listOf("capture BLUETOOTH null"), platform.started)
    }

    private class FakePlatform : ReceiverAccess.Platform<UsbDeviceInfo> {
        val permitted = mutableSetOf<String>()
        val usbRequests = mutableListOf<Pair<String, Long>>()
        val started = mutableListOf<String>()
        val messages = mutableListOf<String>()
        val enrollmentFailures = mutableListOf<String>()
        val flashFailures = mutableListOf<String>()
        var bluetoothRequests = 0
        var noReceiverNotices = 0
        var missingBluetooth = emptyList<String>()
        var usbPromptError: RuntimeException? = null

        override fun info(device: UsbDeviceInfo) = device.copy(hasPermission = device.hasPermission || device.name in permitted)
        override var selectedDevice: UsbDeviceInfo? = null
        override var selectedTransport = ConnectionMode.USB
        override var receiverBusy = false
        override val flashReserved = false
        override val enrollmentBusy = false
        override fun refreshDevices() = Unit
        override fun selectDevice(device: UsbDeviceInfo) {
            selectedDevice = device
        }
        override fun planPlugInCapture(vendorId: Int, usbReserved: Boolean) = AutoRecording.Plan(false, false)
        override fun requestUsbPermission(device: UsbDeviceInfo, requestId: Long) {
            usbPromptError?.let { throw it }
            usbRequests += device.name to requestId
        }
        override fun clearUsbGrant() = Unit
        override fun missingBluetoothPermissions() = missingBluetooth
        override fun requestBluetoothPermissions(missing: List<String>) {
            bluetoothRequests++
        }
        override fun startCapture(mode: ConnectionMode, device: UsbDeviceInfo?, autoRecord: Boolean?) {
            started += "capture $mode ${device?.name}"
        }
        override fun startEnrollment(device: UsbDeviceInfo) {
            started += "enroll ${device.name}"
        }
        override fun enrollmentWaiting(forUsb: Boolean) = Unit
        override fun enrollmentFailed(reason: String) {
            enrollmentFailures += reason
        }
        override fun flashPermissionGranted(device: UsbDeviceInfo) {
            started += "flash ${device.name}"
        }
        override fun flashFailed(reason: String) {
            flashFailures += reason
        }
        override fun noReceiverFound() {
            noReceiverNotices++
        }
        override fun show(message: String) {
            messages += message
        }
    }
}
