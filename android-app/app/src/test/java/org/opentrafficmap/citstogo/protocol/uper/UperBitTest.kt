package org.opentrafficmap.citstogo.protocol.uper

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UperBitTest {
    @Test
    fun constrainedValuesRoundTrip() {
        val ranges = listOf(0L..0L, 0L..1L, 0L..255L, 1L..10_000L, -900_000_000L..900_000_001L, 0L..0xffff_ffffL)
        val writer = UperBitWriter()
        val written = ranges.flatMap { listOf(it.first, (it.first + it.last) / 2, it.last) }
        ranges.forEach { range ->
            listOf(range.first, (range.first + range.last) / 2, range.last).forEach { writer.constrained(it, range.first, range.last) }
        }
        writer.bit(true)

        val reader = UperBitReader(writer.toByteArray())
        val read = ranges.flatMap { range -> List(3) { reader.constrained(range.first, range.last) } }
        assertEquals(written, read)
        assertTrue(reader.bit())
        assertTrue(reader.remainingBits < 8)
    }

    @Test
    fun bitsArePackedMostSignificantFirst() {
        val writer = UperBitWriter()
        writer.bit(true)
        writer.constrained(5, 0, 7)
        writer.bits(0x1ff, 9)
        assertArrayEquals(byteArrayOf(0xdf.toByte(), 0xf8.toByte()), writer.toByteArray())

        val reader = UperBitReader(writer.toByteArray())
        assertTrue(reader.bit())
        assertEquals(5, reader.constrained(0, 7))
        assertEquals(0x1ff, reader.bits(9))
    }

    @Test
    fun writerRejectsValuesOutsideTheirRange() {
        assertThrows(IllegalArgumentException::class.java) { UperBitWriter().constrained(256, 0, 255) }
    }

    @Test
    fun readingPastTheEndFails() {
        val reader = UperBitReader(byteArrayOf(0x00))
        reader.skipBits(7)
        assertFalse(reader.bit())
        assertThrows(UperDecodeException::class.java) { reader.bit() }
    }

    @Test
    fun inRangeRejectsValuesAboveTheMaximum() {
        // 0..2 takes two bits, so 3 is representable but invalid.
        assertEquals(2, UperBitReader(byteArrayOf(0x80.toByte())).inRange(0, 2))
        assertThrows(UperDecodeException::class.java) { UperBitReader(byteArrayOf(0xc0.toByte())).inRange(0, 2) }
    }

    @Test
    fun choiceAndEnumeratedHonourTheExtensionBit() {
        val writer = UperBitWriter()
        writer.bit(false)
        writer.constrained(2, 0, 2)
        writer.constrained(9, 0, 9)
        val reader = UperBitReader(writer.toByteArray())
        assertEquals(2, reader.choiceIndex(rootChoices = 3, extensible = true))
        assertEquals(9, reader.enumerated(rootValues = 10, extensible = false))

        assertThrows(UperDecodeException::class.java) {
            UperBitReader(byteArrayOf(0x80.toByte())).choiceIndex(rootChoices = 3, extensible = true)
        }
    }

    @Test
    fun skipsShortAndLongOpenTypes() {
        val short = UperBitWriter().apply {
            bits(3, 8) // length 3
            bits(0, 24)
            bits(0xab, 8)
        }
        UperBitReader(short.toByteArray()).run {
            skipOpenType()
            assertEquals(0xab, bits(8))
        }

        val long = UperBitWriter().apply {
            bits(0b10, 2)
            bits(300, 14)
            repeat(300) { bits(0, 8) }
            bits(0xcd, 8)
        }
        UperBitReader(long.toByteArray()).run {
            skipOpenType()
            assertEquals(0xcd, bits(8))
        }
    }

    @Test
    fun skipsFragmentedOpenTypes() {
        // One 16K fragment, then the final length of 2 octets after it.
        val writer = UperBitWriter().apply {
            bits(0b11, 2)
            bits(1, 6)
            repeat(16_384) { bits(0, 8) }
            bits(2, 8)
            bits(0, 16)
            bits(0xef, 8)
        }
        UperBitReader(writer.toByteArray()).run {
            skipOpenType()
            assertEquals(0xef, bits(8))
        }
    }

    @Test
    fun skipsRegionalExtensions() {
        val writer = UperBitWriter().apply {
            constrained(2, 1, 4) // two extensions
            constrained(7, 0, 255)
            bits(1, 8)
            bits(0, 8)
            constrained(8, 0, 255)
            bits(0, 8)
            bits(0x5a, 8)
        }
        UperBitReader(writer.toByteArray()).run {
            skipRegionalExtensions()
            assertEquals(0x5a, bits(8))
        }
    }
}
