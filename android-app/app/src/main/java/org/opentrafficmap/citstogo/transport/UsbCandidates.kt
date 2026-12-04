package org.opentrafficmap.citstogo.transport

import org.opentrafficmap.citstogo.pcap.AutoRecording

/** How well a USB device matches the CITS-to-go receiver. The firmware only talks over USB-Serial-JTAG. */
internal enum class UsbSupport {
    /** Espressif USB-Serial-JTAG: the port the firmware streams CTG frames on. */
    Receiver,

    /** Another Espressif interface (for example a TinyUSB build). Worth trying, but ranked lower. */
    Espressif,

    /** Any other vendor. Never opened unless the user picks it explicitly. */
    Unsupported,
    ;

    val automatic: Boolean get() = this != Unsupported

    /**
     * Whether line coding and DTR/RTS are sent on open. The USB-Serial-JTAG streams without them, and there
     * those lines drive the chip's reset and download mode.
     */
    val needsLineSetup: Boolean get() = this != Receiver

    companion object {
        const val ESPRESSIF_USB_JTAG_SERIAL_PRODUCT_ID = 0x1001

        fun of(vendorId: Int, productId: Int): UsbSupport = when {
            !AutoRecording.isReceiver(vendorId) -> Unsupported
            productId == ESPRESSIF_USB_JTAG_SERIAL_PRODUCT_ID -> Receiver
            else -> Espressif
        }
    }
}

/** The identity of a USB device as far as receiver selection is concerned. */
internal data class UsbCandidate(val name: String, val vendorId: Int, val productId: Int) {
    val support: UsbSupport get() = UsbSupport.of(vendorId, productId)
}

/** Which attached USB device a capture uses. Pure, so it is shared by the UI and the engine. */
internal object UsbCandidates {
    /** The best receiver to select without asking the user, or null when no Espressif device is attached. */
    fun <T> automatic(devices: Collection<T>, candidate: (T) -> UsbCandidate): T? = devices
        .map { it to candidate(it) }
        .filter { (_, info) -> info.support.automatic }
        .minWithOrNull(compareBy<Pair<T, UsbCandidate>> { (_, info) -> info.support.ordinal }.thenBy { (_, info) -> info.name })
        ?.first

    /**
     * The device named [requestedName] if it is still attached; the user picked it, so any vendor is allowed.
     * Otherwise the [automatic] choice. Never falls back to an arbitrary device: on a car head unit that may be
     * the WiFi chip or a DAB receiver.
     */
    fun <T> choose(devices: Collection<T>, requestedName: String?, candidate: (T) -> UsbCandidate): T? =
        requestedName?.let { name -> devices.firstOrNull { candidate(it).name == name } }
            ?: automatic(devices, candidate)

    /** Receivers first, then by name; the order the device list is shown in. */
    fun <T> sorted(devices: Collection<T>, candidate: (T) -> UsbCandidate): List<T> =
        devices.sortedWith(compareBy<T> { candidate(it).support.ordinal }.thenBy { candidate(it).name })
}

/** A USB interface descriptor, reduced to what [UsbSerialInterfaces] needs. */
internal data class UsbInterfaceInfo(
    val index: Int,
    val interfaceClass: Int,
    val hasBulkIn: Boolean,
    val hasBulkOut: Boolean,
)

/**
 * The interfaces a CDC-ACM serial link claims: the data interface carrying the bulk endpoints and, if present,
 * the communication interface for line coding and DTR/RTS. Other interfaces (JTAG, or the functions of an
 * unrelated composite device) are left to their drivers.
 */
internal data class UsbSerialInterfaces(val control: Int?, val data: Int) {
    companion object {
        const val CLASS_COMM = 2
        const val CLASS_CDC_DATA = 10

        fun select(interfaces: List<UsbInterfaceInfo>): UsbSerialInterfaces? {
            val bulk = interfaces.filter { it.hasBulkIn && it.hasBulkOut }
            val data = bulk.firstOrNull { it.interfaceClass == CLASS_CDC_DATA } ?: bulk.firstOrNull() ?: return null
            // A CDC function lists its communication interface right before its data interface.
            val comm = interfaces.filter { it.interfaceClass == CLASS_COMM && it.index != data.index }
            val control = comm.lastOrNull { it.index < data.index } ?: comm.firstOrNull()
            return UsbSerialInterfaces(control?.index, data.index)
        }
    }
}
