package org.opentrafficmap.citstogo.protocol.uper

/** Reads ITU-T X.691 unaligned PER. Every read past the end throws [UperDecodeException]. */
internal class UperBitReader(private val bytes: ByteArray, byteOffset: Int = 0) {
    private var bitOffset = byteOffset * 8

    val remainingBits: Int get() = bytes.size * 8 - bitOffset

    fun bit(): Boolean = bits(1) != 0L

    fun bits(width: Int): Long {
        require(width in 0..64)
        if (remainingBits < width) throw UperDecodeException("PER payload ended early")
        var value = 0L
        repeat(width) {
            val byte = bytes[bitOffset / 8].toInt() and 0xff
            value = (value shl 1) or ((byte ushr (7 - bitOffset % 8)) and 1).toLong()
            bitOffset += 1
        }
        return value
    }

    fun constrained(minimum: Long, maximum: Long): Long = minimum + bits(widthOf(maximum - minimum + 1))

    /** [constrained], rejecting values that fit the bit width but exceed [maximum]. */
    fun inRange(minimum: Long, maximum: Long): Long {
        val value = constrained(minimum, maximum)
        if (value > maximum) throw UperDecodeException("Value $value is outside $minimum..$maximum")
        return value
    }

    fun signedConstrained(minimum: Int, maximum: Int): Int =
        constrained(minimum.toLong(), maximum.toLong()).toInt()

    fun sequenceLength(minimum: Int, maximum: Int): Int =
        constrained(minimum.toLong(), maximum.toLong()).toInt()

    fun skipBits(width: Int) {
        require(width >= 0)
        if (remainingBits < width) throw UperDecodeException("PER payload ended early")
        bitOffset += width
    }

    fun skipOctets(octets: Int) {
        skipBits(octets * 8)
    }

    fun skipNormallySmallLength() {
        if (!bit()) {
            skipBits(6)
        } else {
            val octets = bits(7).toInt()
            skipBits(octets * 8)
        }
    }

    /** An unconstrained length determinant of up to 16383; fragmented lengths are not supported. */
    fun lengthDeterminant(): Int = when {
        !bit() -> bits(7).toInt()
        !bit() -> bits(14).toInt()
        else -> throw UperDecodeException("Fragmented PER lengths are not supported")
    }

    /** Skips an open type, including fragmented ones: each fragment of 16K–64K octets precedes the next length. */
    fun skipOpenType() {
        while (true) {
            if (!bit()) return skipOctets(bits(7).toInt())
            if (!bit()) return skipOctets(bits(14).toInt())
            val fragments = bits(6).toInt()
            if (fragments !in 1..4) throw UperDecodeException("Unsupported open type length determinant")
            skipOctets(fragments * FRAGMENT_OCTETS)
        }
    }

    /**
     * Skips the extension additions of a SEQUENCE whose extension bit is set: the bitmap of the present additions
     * after its normally small length, then each present addition as an open type.
     */
    fun skipExtensionAdditions() {
        val count = if (!bit()) bits(6).toInt() + 1 else lengthDeterminant()
        val present = (1..count).count { bit() }
        repeat(present) { skipOpenType() }
    }

    /** The index of a CHOICE alternative in its root. Extension alternatives are not supported. */
    fun choiceIndex(rootChoices: Int, extensible: Boolean): Int {
        if (extensible && bit()) throw UperDecodeException("CHOICE extension is not supported")
        return bits(widthOf(rootChoices.toLong())).toInt()
    }

    /** An ENUMERATED value in its root. Extension values are not supported. */
    fun enumerated(rootValues: Int, extensible: Boolean): Int {
        if (extensible && bit()) throw UperDecodeException("ENUMERATED extension is not supported")
        return bits(widthOf(rootValues.toLong())).toInt()
    }

    /** Skips the `SEQUENCE (SIZE(1..4)) OF RegionalExtension` used throughout the DSRC and CDD modules. */
    fun skipRegionalExtensions() {
        repeat(sequenceLength(1, 4)) {
            constrained(0, 255)
            skipOpenType()
        }
    }

    private companion object {
        const val FRAGMENT_OCTETS = 16_384

        /** Bits needed for [count] distinct values. */
        fun widthOf(count: Long): Int = if (count <= 1) 0 else 64 - java.lang.Long.numberOfLeadingZeros(count - 1)
    }
}

class UperDecodeException(message: String) : Exception(message)
