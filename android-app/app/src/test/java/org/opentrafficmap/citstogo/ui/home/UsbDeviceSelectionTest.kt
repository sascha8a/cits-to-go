package org.opentrafficmap.citstogo.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbDeviceSelectionTest {
    private fun device(name: String, vendorId: Int, productId: Int = 0x1001) =
        UsbDeviceOption(name, vendorId, productId, label = name, hasPermission = false)

    private val receiver = device("/dev/bus/usb/001/005", 0x303a)
    private val secondReceiver = device("/dev/bus/usb/001/006", 0x303a)
    private val dab = device("/dev/bus/usb/001/002", 0x16c0)

    @Test
    fun otherDevicesAloneLeaveNothingSelected() {
        assertNull(UsbDeviceSelection().updated(listOf(dab)).selectedName)
    }

    @Test
    fun aReceiverPluggedInLaterIsSelectedAndListedFirst() {
        val selection = UsbDeviceSelection().updated(listOf(dab)).updated(listOf(dab, receiver))

        assertEquals(receiver.name, selection.selectedName)
        assertEquals(listOf(receiver, dab), selection.devices)
    }

    @Test
    fun theUsersPickIsKeptWhileAttached() {
        val attached = listOf(dab, receiver, secondReceiver)
        val picked = UsbDeviceSelection().updated(attached).select(secondReceiver.name)
        assertEquals(secondReceiver.name, picked.updated(attached).selectedName)

        val foreign = picked.select(dab.name).updated(attached)
        assertEquals(dab.name, foreign.selectedName)
    }

    @Test
    fun aDetachedForeignPickFallsBackToTheReceiver() {
        val picked = UsbDeviceSelection().updated(listOf(dab, receiver)).select(dab.name)

        assertEquals(receiver.name, picked.updated(listOf(receiver)).selectedName)
        assertNull(picked.updated(emptyList()).selectedName)
    }

    @Test
    fun selectorShowsOnlyWhenThereIsSomethingToDecideOrExplain() {
        fun visible(vararg devices: UsbDeviceOption) = usbSelectorVisible(devices.toList(), PacketSource.USB, false)

        assertFalse("the one receiver needs no choice", visible(receiver))
        assertTrue("no device at all", visible())
        assertTrue("only other devices", visible(dab))
        assertTrue("two receivers", visible(receiver, secondReceiver))
        assertTrue("receiver among others", visible(receiver, dab))
    }

    @Test
    fun selectorHidesForOtherSourcesAndWhileCapturing() {
        assertFalse(usbSelectorVisible(emptyList(), PacketSource.BLUETOOTH, false))
        assertFalse(usbSelectorVisible(emptyList(), PacketSource.PCAP, false))
        assertFalse(usbSelectorVisible(listOf(receiver, dab), PacketSource.USB, true))
    }
}
