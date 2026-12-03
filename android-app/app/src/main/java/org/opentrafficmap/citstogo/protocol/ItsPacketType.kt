package org.opentrafficmap.citstogo.protocol

/** ITS message types counted per station, by ITS PDU header `messageId`. */
enum class ItsPacketType(val messageId: Int, val label: String) {
    DENM(1, "DENM"),
    CAM(2, "CAM"),
    SPATEM(4, "SPATEM"),
    MAPEM(5, "MAPEM"),
    IVIM(6, "IVIM"),
    SREM(9, "SREM"),
    SSEM(10, "SSEM"),
    ;

    companion object {
        fun fromMessageId(messageId: Int): ItsPacketType? =
            entries.firstOrNull { it.messageId == messageId }
    }
}
