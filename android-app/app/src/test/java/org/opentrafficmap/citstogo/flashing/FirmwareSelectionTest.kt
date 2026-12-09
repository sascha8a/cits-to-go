package org.opentrafficmap.citstogo.flashing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FirmwareSelectionTest {
    private val xiao = FirmwareBoard("xiao", "XIAO")
    private val zero = FirmwareBoard("zero", "Zero")

    private fun image(firmware: String) = FirmwareImage(firmware, firmware, "", "xiao", "$firmware.bin", "u", 1, null)

    @Test
    fun aSingleBoardIsSelectedAutomatically() {
        assertEquals(xiao, FirmwareSelection.board(listOf(xiao), null))
    }

    @Test
    fun severalBoardsNeedAnExplicitChoice() {
        assertNull(FirmwareSelection.board(listOf(xiao, zero), null))
        assertNull(FirmwareSelection.board(listOf(xiao, zero), "gone"))
    }

    @Test
    fun aPreviousBoardIsKeptWhileTheReleaseStillOffersIt() {
        assertEquals(zero, FirmwareSelection.board(listOf(xiao, zero), "zero"))
    }

    @Test
    fun imageKeepsThePreviousFirmwareOtherwiseTakesTheFirst() {
        val images = listOf(image("standard"), image("special"))

        assertEquals("special", FirmwareSelection.image(images, "special")?.firmwareId)
        assertEquals("standard", FirmwareSelection.image(images, "other")?.firmwareId)
        assertNull(FirmwareSelection.image(emptyList(), null))
    }

    @Test
    fun deviceSelectionNeverGuessesBetweenSeveralDevices() {
        val a = FlashDevice("/dev/a", "A")
        val b = FlashDevice("/dev/b", "B")

        assertEquals(a, FirmwareSelection.device(listOf(a), null))
        assertNull(FirmwareSelection.device(listOf(a, b), null))
        assertEquals(b, FirmwareSelection.device(listOf(a, b), "/dev/b"))
    }

    @Test
    fun aDetachedChoiceFallsBackOnlyToTheSoleRemainingDevice() {
        val a = FlashDevice("/dev/a", "A")
        val b = FlashDevice("/dev/b", "B")

        assertEquals(a, FirmwareSelection.device(listOf(a), "/dev/b"))
        assertNull(FirmwareSelection.device(listOf(a, b), "/dev/c"))
        assertNull(FirmwareSelection.device(emptyList(), "/dev/a"))
    }
}
