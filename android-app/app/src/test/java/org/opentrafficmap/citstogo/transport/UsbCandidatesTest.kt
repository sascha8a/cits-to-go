package org.opentrafficmap.citstogo.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsbCandidatesTest {
    private val receiver = UsbCandidate("/dev/bus/usb/001/007", 0x303a, 0x1001)
    private val otherEspressif = UsbCandidate("/dev/bus/usb/001/002", 0x303a, 0x4001)

    // The head unit from issue #42: none of these may be opened automatically.
    private val wifi = UsbCandidate("/dev/bus/usb/001/002", 0x0bda, 0xb812)
    private val dab = UsbCandidate("/dev/bus/usb/001/003", 0x16c0, 0x05dc)
    private val arduino = UsbCandidate("/dev/bus/usb/001/004", 0x1a86, 0x7523)
    private val penDrive = UsbCandidate("/dev/bus/usb/001/005", 0x0781, 0x5567)
    private val headUnit = listOf(wifi, dab, arduino, penDrive)

    private fun choose(devices: List<UsbCandidate>, requested: String? = null) =
        UsbCandidates.choose(devices, requested) { it }

    @Test
    fun classifiesBySupport() {
        assertEquals(UsbSupport.Receiver, receiver.support)
        assertEquals(UsbSupport.Espressif, otherEspressif.support)
        assertEquals(UsbSupport.Unsupported, dab.support)
    }

    @Test
    fun headUnitWithoutReceiverChoosesNothing() {
        assertNull(choose(headUnit))
        assertNull(UsbCandidates.automatic(headUnit) { it })
    }

    @Test
    fun receiverIsFoundAmongOtherDevicesWhicheverComesFirst() {
        assertEquals(receiver, choose(headUnit + receiver))
        assertEquals(receiver, choose(listOf(receiver) + headUnit))
    }

    @Test
    fun usbSerialJtagIsPreferredOverOtherEspressifInterfaces() {
        assertEquals(receiver, choose(listOf(otherEspressif, receiver)))
        assertEquals(otherEspressif, choose(listOf(otherEspressif, dab)))
    }

    @Test
    fun anExplicitPickIsHonouredForAnyVendor() {
        assertEquals(dab, choose(headUnit + receiver, requested = dab.name))
    }

    @Test
    fun aDetachedPickFallsBackToTheReceiverNotAnotherDevice() {
        // After a reset the receiver re-enumerates under a new name.
        assertEquals(receiver, choose(headUnit + receiver, requested = "/dev/bus/usb/001/006"))
        assertNull(choose(headUnit, requested = "/dev/bus/usb/001/006"))
    }

    @Test
    fun sortsReceiversFirst() {
        assertEquals(listOf(receiver, otherEspressif, wifi, dab), UsbCandidates.sorted(listOf(dab, otherEspressif, wifi, receiver)) { it })
    }
}

class UsbSerialInterfacesTest {
    private fun info(index: Int, cls: Int, bulk: Boolean = false) = UsbInterfaceInfo(index, cls, bulk, bulk)

    @Test
    fun esp32UsbSerialJtagClaimsOnlyTheCdcPairNotJtag() {
        val esp = listOf(info(0, 2), info(1, 10, bulk = true), info(2, 255, bulk = true))
        assertEquals(UsbSerialInterfaces(control = 0, data = 1), UsbSerialInterfaces.select(esp))
    }

    @Test
    fun deviceWithoutBulkPairIsNotSerial() {
        val hid = listOf(info(0, 3), UsbInterfaceInfo(1, 255, hasBulkIn = true, hasBulkOut = false))
        assertNull(UsbSerialInterfaces.select(hid))
    }

    @Test
    fun vendorSerialUsesItsBulkInterfaceWithoutControl() {
        assertEquals(UsbSerialInterfaces(control = null, data = 0), UsbSerialInterfaces.select(listOf(info(0, 255, bulk = true))))
    }

    @Test
    fun compositeDevicePairsControlWithItsDataInterface() {
        val composite = listOf(info(0, 1), info(1, 1), info(2, 2), info(3, 10, bulk = true))
        assertEquals(UsbSerialInterfaces(control = 2, data = 3), UsbSerialInterfaces.select(composite))
    }

    @Test fun onlyTheReceiverIsOpenedWithoutLineSetup() {
        assertEquals(
            listOf(UsbSupport.Espressif, UsbSupport.Unsupported),
            UsbSupport.entries.filter { it.needsLineSetup },
        )
    }
}
