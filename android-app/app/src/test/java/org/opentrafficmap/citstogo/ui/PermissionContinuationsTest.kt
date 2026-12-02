package org.opentrafficmap.citstogo.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionContinuationsTest {
    private val permissions = PermissionContinuations(initialRequestId = 100L)

    @Test
    fun usbResultMustMatchBothRequestAndDeviceAndCanOnlyResumeOnce() {
        val action = UsbAction.Capture(autoRecord = true)
        val request = requireNotNull(permissions.awaitUsb("receiver-1", action))
        assertNull(permissions.awaitUsb("receiver-2", UsbAction.Flash))
        assertNull(permissions.finishUsb(request + 1, "receiver-1"))
        assertNull(permissions.finishUsb(request, "receiver-2"))
        assertEquals(action, permissions.finishUsb(request, "receiver-1"))
        assertNull(permissions.finishUsb(request, "receiver-1"))
    }

    @Test
    fun lateUsbGrantAfterDetachCannotResumeAReplacementRequest() {
        val first = requireNotNull(permissions.awaitUsb("receiver-1", UsbAction.Enroll))
        assertEquals(UsbAction.Enroll, permissions.usbDetached("receiver-1"))
        val second = requireNotNull(permissions.awaitUsb("receiver-2", UsbAction.Flash))
        assertNull(permissions.finishUsb(first, "receiver-1"))
        // Android may omit the device from a denial.
        assertEquals(UsbAction.Flash, permissions.finishUsb(second, null))
    }

    @Test
    fun bluetoothGrantResumesTheOriginalWorkflowOnlyOnce() {
        assertTrue(permissions.awaitBluetooth(BluetoothAction.Capture))
        assertFalse(permissions.awaitBluetooth(BluetoothAction.Enroll))
        assertEquals(BluetoothAction.Capture, permissions.finishBluetooth())
        assertNull(permissions.finishBluetooth())
    }

    @Test
    fun locationPromptsCoalesceAndRevocationCancelsOnlyTheCamContinuation() {
        assertTrue(permissions.awaitLocation(forCam = false))
        assertFalse(permissions.awaitLocation(forCam = true))
        assertTrue(permissions.finishLocation())

        assertTrue(permissions.awaitLocation(forCam = true))
        permissions.cancelPendingCam()
        assertFalse(permissions.awaitLocation(forCam = false))
        assertFalse(permissions.finishLocation())
        assertTrue(permissions.awaitLocation(forCam = false))
    }
}
