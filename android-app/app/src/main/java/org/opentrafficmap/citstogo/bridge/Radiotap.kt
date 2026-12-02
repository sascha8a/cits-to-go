package org.opentrafficmap.citstogo.bridge

/** Per-frame radio metadata; null when not measured. */
data class RadioInformation(
    val rssiDbm: Int? = null,
    val frequencyMhz: Int? = null,
)

data class RadioHeader(val information: RadioInformation, val frameOffset: Int)

/**
 * Radiotap header (PCAP link type 127), always little-endian. Unknown values are omitted from the
 * present bitmap rather than written as zero. The reader stops at the first field beyond
 * [KNOWN_FIELDS]; the frame offset comes from the header length.
 */
object Radiotap {
    const val LINK_TYPE = 127

    private const val VERSION = 0

    /** version, pad, length, first present word */
    private const val FIXED_PART_BYTES = 8

    private const val EXTENSION_BIT = 1 shl 31

    private const val FIELD_CHANNEL = 3
    private const val FIELD_DBM_ANTSIGNAL = 5

    /** Size and alignment of fields 0 (TSFT) through 15 (TX flags), per the radiotap spec. */
    private val KNOWN_FIELDS = listOf(
        8 to 8, // timestamp in microseconds
        1 to 1, // flags
        1 to 1, // data rate
        4 to 2, // channel: frequency in MHz, then channel flags
        4 to 1, // FHSS hop number and pattern
        1 to 1, // signal strength above the antenna noise floor, dBm
        1 to 1, // antenna noise floor, dBm
        2 to 2, // lock quality
        2 to 2, // transmit attenuation
        1 to 1, // TX attenuation, dB
        1 to 1, // transmit power, dBm
        1 to 1, // antenna index
        1 to 1, // signal, dB relative
        1 to 1, // noise, dB relative
        2 to 2, // receive flags
        2 to 2, // transmit flags
    )

    /** OFDM | 5 GHz */
    private const val CHANNEL_FLAGS_OFDM_5GHZ = 0x0040 or 0x0100

    val EMPTY_HEADER: ByteArray = header(RadioInformation())

    /** Out-of-range values are omitted, not clipped. */
    fun header(information: RadioInformation): ByteArray {
        val frequency = information.frequencyMhz?.takeIf { it in 1..0xffff }
        val signal = information.rssiDbm?.takeIf { it in Byte.MIN_VALUE..Byte.MAX_VALUE }
        val channelBytes = if (frequency == null) 0 else 4
        val signalBytes = if (signal == null) 0 else 1
        val header = ByteArray(FIXED_PART_BYTES + channelBytes + signalBytes)
        putShort(header, 2, header.size)
        putInt(
            header,
            4,
            (if (frequency != null) 1 shl FIELD_CHANNEL else 0) or
                (if (signal != null) 1 shl FIELD_DBM_ANTSIGNAL else 0),
        )
        var offset = FIXED_PART_BYTES
        if (frequency != null) {
            putShort(header, offset, frequency)
            putShort(header, offset + 2, CHANNEL_FLAGS_OFDM_5GHZ)
            offset += 4
        }
        if (signal != null) header[offset] = signal.toByte()
        return header
    }

    /** @throws IllegalArgumentException if [record] has no valid radiotap header. */
    fun split(record: ByteArray): RadioHeader {
        require(record.size > FIXED_PART_BYTES) { "Radiotap header is truncated" }
        val version = record[0].toInt() and 0xff
        require(version == VERSION) { "Unsupported radiotap version $version" }
        val headerLength = u16(record, 2)
        require(headerLength in FIXED_PART_BYTES..record.size) {
            "Radiotap header length $headerLength does not fit the ${record.size} byte record"
        }
        val fields = fieldOffsets(record, headerLength)
        return RadioHeader(
            information = RadioInformation(
                rssiDbm = fields[FIELD_DBM_ANTSIGNAL]?.let { record[it].toInt().toByte().toInt() },
                frequencyMhz = fields[FIELD_CHANNEL]?.let { u16(record, it) }?.takeIf { it > 0 },
            ),
            frameOffset = headerLength,
        )
    }

    private fun fieldOffsets(record: ByteArray, headerLength: Int): Map<Int, Int> {
        val words = mutableListOf<Int>()
        var wordOffset = 4
        while (wordOffset + 4 <= headerLength) {
            val word = u32(record, wordOffset)
            words += word
            if (word and EXTENSION_BIT == 0) break
            wordOffset += 4
        }
        // The fixed part holds the first bitmap word; every announced extension adds another.
        var offset = FIXED_PART_BYTES + 4 * (words.size - 1)
        val fields = mutableMapOf<Int, Int>()
        for (wordIndex in words.indices) {
            val word = words[wordIndex]
            for (bit in 0 until 32) {
                // Bit 31 is the extension bit in all but the last word.
                if (bit == 31 && wordIndex < words.size - 1) continue
                if (word and (1 shl bit) == 0) continue
                val index = wordIndex * 32 + bit
                val (size, alignment) = KNOWN_FIELDS.getOrNull(index) ?: return fields
                offset = (offset + alignment - 1) / alignment * alignment
                require(offset + size <= headerLength) {
                    "Radiotap field $index runs past the $headerLength byte header"
                }
                fields[index] = offset
                offset += size
            }
        }
        return fields
    }

    private fun u16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)

    private fun u32(bytes: ByteArray, offset: Int): Int {
        var result = 0
        for (index in 3 downTo 0) result = (result shl 8) or (bytes[offset + index].toInt() and 0xff)
        return result
    }

    private fun putShort(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value and 0xff).toByte()
        bytes[offset + 1] = ((value ushr 8) and 0xff).toByte()
    }

    private fun putInt(bytes: ByteArray, offset: Int, value: Int) {
        for (index in 0 until 4) bytes[offset + index] = ((value ushr (8 * index)) and 0xff).toByte()
    }
}
