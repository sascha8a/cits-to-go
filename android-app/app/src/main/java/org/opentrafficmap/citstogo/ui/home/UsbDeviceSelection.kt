package org.opentrafficmap.citstogo.ui.home

import org.opentrafficmap.citstogo.transport.UsbCandidate
import org.opentrafficmap.citstogo.transport.UsbCandidates
import org.opentrafficmap.citstogo.transport.UsbSupport

/** An attached USB device as the home page lists it. */
internal data class UsbDeviceOption(
    val name: String,
    val vendorId: Int,
    val productId: Int,
    val label: String,
    val hasPermission: Boolean,
) {
    val candidate: UsbCandidate get() = UsbCandidate(name, vendorId, productId)
    val support: UsbSupport get() = candidate.support
}

/** The attached USB devices, receivers first, and the one a capture will use. */
internal data class UsbDeviceSelection(
    val devices: List<UsbDeviceOption> = emptyList(),
    val selectedName: String? = null,
) {
    /** Keeps the user's pick while it is attached; otherwise selects a receiver, never another vendor's device. */
    fun updated(attached: List<UsbDeviceOption>) = UsbDeviceSelection(
        devices = UsbCandidates.sorted(attached) { it.candidate },
        selectedName = UsbCandidates.choose(attached, selectedName) { it.candidate }?.name,
    )

    fun select(name: String) = copy(selectedName = name)
}

/** There is only something to decide, or to explain, when the receiver is not the one obvious device. */
internal fun usbSelectorVisible(devices: List<UsbDeviceOption>, source: PacketSource, sourceActive: Boolean): Boolean =
    source == PacketSource.USB && !sourceActive && (devices.size > 1 || devices.none { it.support.automatic })
