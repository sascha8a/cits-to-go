package org.opentrafficmap.citstogo.transport

import java.io.IOException

/** Why a receiver link is not working. The UI and the retry policy tell failures apart by this. */
enum class LinkFailure {
    /** No receiver is attached (USB) or advertising (Bluetooth). */
    NoDevice,

    /** Android permission for the device is missing, was refused or the prompt got no answer. */
    PermissionDenied,

    /** The USB device is attached and permitted, but Android would not open it. */
    OpenDenied,

    /** Another driver or app holds the serial interface. */
    InterfaceBusy,

    /** The USB device has no serial interface. */
    NotSerial,

    BluetoothUnavailable,

    /** The link opened but never delivered a valid CITS-to-go frame. */
    NoCtgData,

    /** The USB device keeps dropping off the bus right after being opened. */
    DeviceResetting,

    /** A verified receiver stopped delivering frames. */
    Silent,

    IoError,
    ;

    companion object {
        fun of(error: Exception): LinkFailure = (error as? LinkException)?.kind ?: IoError
    }
}

internal class LinkException(val kind: LinkFailure, message: String) : IOException(message)
