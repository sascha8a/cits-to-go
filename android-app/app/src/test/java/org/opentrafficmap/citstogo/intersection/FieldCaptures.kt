package org.opentrafficmap.citstogo.intersection

import java.io.File
import org.junit.Assume.assumeTrue

/**
 * Reads optional local field captures, which are excluded from Git. Set FIELD_PCAP_DIR
 * to run against a specific fixture directory and require its captures to be present.
 */
object FieldCaptures {
    /** Road-side units sending SPATEM, MAPEM and DENM, plus one passenger car CAM. */
    const val INTERSECTION_AND_CAM = "cits-1785335702733.pcap"

    /** The IEEE 802.11 frames of [fileName], exactly as they were captured. */
    fun frames(fileName: String = INTERSECTION_AND_CAM): List<ByteArray> {
        val fixtureDirectory = System.getenv("FIELD_PCAP_DIR")?.takeIf { it.isNotBlank() }
        val pcap = if (fixtureDirectory != null) {
            File(fixtureDirectory, fileName).also {
                check(it.isFile) { "Missing field capture: ${it.absolutePath}" }
            }
        } else {
            val local = listOf(File("../../$fileName"), File("../$fileName"), File(fileName))
                .firstOrNull { it.isFile }
            assumeTrue("Optional field capture $fileName is missing; set FIELD_PCAP_DIR to supply it", local != null)
            checkNotNull(local)
        }
        val bytes = pcap.readBytes()
        require(intLE(bytes, 0) == 0xA1B2C3D4.toInt()) { "Not a little-endian pcap: $fileName" }
        var offset = 24
        val frames = mutableListOf<ByteArray>()
        while (offset + 16 <= bytes.size) {
            val capturedLength = intLE(bytes, offset + 8)
            offset += 16
            if (offset + capturedLength > bytes.size) break
            frames += bytes.copyOfRange(offset, offset + capturedLength)
            offset += capturedLength
        }
        return frames
    }

    private fun intLE(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8) or
            ((bytes[offset + 2].toInt() and 0xff) shl 16) or
            ((bytes[offset + 3].toInt() and 0xff) shl 24)
}
