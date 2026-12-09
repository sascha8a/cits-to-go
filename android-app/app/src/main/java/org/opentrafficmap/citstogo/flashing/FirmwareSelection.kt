package org.opentrafficmap.citstogo.flashing

/** A USB device the flasher could write to. [id] is the Android device path, [label] what the user sees. */
data class FlashDevice(val id: String, val label: String)

/** The choices the flashing page makes for the user, kept free of Android types so they can be tested. */
object FirmwareSelection {
    /** The previous board if this release offers it, the only board if there is just one, otherwise none. */
    fun board(boards: List<FirmwareBoard>, previousId: String?): FirmwareBoard? =
        boards.firstOrNull { it.id == previousId } ?: boards.singleOrNull()

    /** The previously chosen firmware for this board if still offered, otherwise the first. */
    fun image(images: List<FirmwareImage>, previousFirmwareId: String?): FirmwareImage? =
        images.firstOrNull { it.firmwareId == previousFirmwareId } ?: images.firstOrNull()

    /**
     * The device to flash: the chosen one while it is attached, or the only one. With several and no valid choice
     * nothing is selected, and flashing never falls back to another device.
     */
    fun device(devices: List<FlashDevice>, selectedId: String?): FlashDevice? =
        devices.firstOrNull { it.id == selectedId } ?: devices.singleOrNull()
}
