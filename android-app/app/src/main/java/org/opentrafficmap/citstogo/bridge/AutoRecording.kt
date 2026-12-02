package org.opentrafficmap.citstogo.bridge

import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Auto-connect / auto-record policy for a plugged-in receiver, and recording file naming. */
object AutoRecording {
    const val MIME_TYPE = "application/vnd.tcpdump.pcap"

    const val MISSING_FOLDER_NOTICE = "Auto PCAP needs a folder. Choose one in Settings."

    const val BUSY_NOTICE = "Another capture is running. The plug-in start was ignored."

    const val UNPLUGGED_NOTICE = "Receiver unplugged. Capture and PCAP recording stopped."

    /** Espressif's USB vendor id (XIAO ESP32-C5). */
    const val RECEIVER_VENDOR_ID = 0x303a

    /** The manifest filter also matches generic CDC devices, so the vendor id decides. */
    fun isReceiver(vendorId: Int): Boolean = vendorId == RECEIVER_VENDOR_ID

    private const val PRIMARY_VOLUME = "primary"

    private const val TREE_PATH_MARKER = "/tree/"

    private val nameFormat = DateTimeFormatter.ofPattern("'cits-'uuuuMMdd'-'HHmmss'.pcap'")

    /** `cits-20261017-203012.pcap`, in local time. */
    fun fileName(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        nameFormat.format(Instant.ofEpochMilli(epochMs).atZone(zone))

    /**
     * What a USB plug-in should start. Nothing starts while a connection, replay or flash is running,
     * or in Bluetooth mode. The service re-checks the running state, which the Activity may not know yet.
     */
    fun plan(
        autoConnectEnabled: Boolean,
        autoRecordEnabled: Boolean,
        folderChosen: Boolean,
        connectionActive: Boolean,
        replayActive: Boolean,
        usbTransport: Boolean,
        flashing: Boolean,
    ): Plan {
        if (!autoConnectEnabled || connectionActive || replayActive || flashing || !usbTransport) {
            return Plan(startConnection = false, record = false)
        }
        if (!autoRecordEnabled) return Plan(startConnection = true, record = false)
        if (!folderChosen) return Plan(startConnection = true, record = false, notice = MISSING_FOLDER_NOTICE)
        return Plan(startConnection = true, record = true)
    }

    data class Plan(
        val startConnection: Boolean,
        val record: Boolean,
        /** Why recording was skipped, for the activity log. */
        val notice: String? = null,
    )

    fun isTreeUri(value: String?): Boolean =
        value != null && value.startsWith("content://") && value.contains(TREE_PATH_MARKER)

    /**
     * Human-readable folder of a tree URI, e.g. `.../tree/primary%3ADownload%2FCITS` -> `Download/CITS`.
     * Returns "" when it cannot be decoded.
     */
    fun folderLabel(treeUri: String?): String {
        if (treeUri == null) return ""
        val encoded = treeUri.substringAfterLast(TREE_PATH_MARKER, "").substringBefore('?')
        if (encoded.isBlank()) return ""
        val decoded = percentDecode(encoded)
        val volume = decoded.substringBefore(':', decoded)
        val path = decoded.substringAfter(':', "").trim('/', '\\')
        return when {
            path.isNotBlank() -> path
            volume == PRIMARY_VOLUME -> "Internal storage"
            else -> volume
        }
    }

    /** Unlike URLDecoder, keeps `+` as-is. */
    private fun percentDecode(value: String): String {
        if (!value.contains('%')) return value
        val bytes = ByteArrayOutputStream(value.length)
        var index = 0
        while (index < value.length) {
            val char = value[index]
            if (char == '%' && index + 2 < value.length) {
                val code = value.substring(index + 1, index + 3).toIntOrNull(16)
                if (code != null) {
                    bytes.write(code)
                    index += 3
                    continue
                }
            }
            bytes.write(char.code)
            index += 1
        }
        return runCatching { bytes.toString("UTF-8") }.getOrDefault(value)
    }
}
