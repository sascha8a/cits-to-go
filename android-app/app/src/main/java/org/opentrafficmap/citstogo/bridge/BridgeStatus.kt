package org.opentrafficmap.citstogo.bridge

data class BridgeStatus(
    val running: Boolean = false,
    val usbState: String = "Stopped",
    val mqttState: String = "Disabled",
    val nodeId: String = "",
    val packetTopic: String = "",
    val packets: Long = 0,
    val mqttPublished: Long = 0,
    val mqttQueued: Long = 0,
    val mqttDropped: Long = 0,
    val mqttError: String = "",
    val pcapRecording: Boolean = false,
    val pcapPhase: String = "Stopped",
    val pcapPackets: Long = 0,
    val pcapDropped: Long = 0,
    val pcapError: String = "",
    val observationDropped: Long = 0,
    val replaying: Boolean = false,
    val replayPackets: Long = 0,
    val discoveredDevices: Long = 0,
    val truncated: Long = 0,
    val transportDropped: Long = 0,
    val protocolErrors: Long = 0,
    val txRequested: Long = 0,
    val txSuccessful: Long = 0,
    val txFailed: Long = 0,
    val camEnabled: Boolean = false,
    val camSent: Long = 0,
    val firmwareStatistics: org.opentrafficmap.citstogo.protocol.FirmwareStatistics? = null,
    val bleDebugParameters: BleDebugParameters? = null,
    val intersectionDiagnostics: org.opentrafficmap.citstogo.intersection.IntersectionDiagnostics? = null,
    val lastSremState: String = "",
    val lastSremSummary: String = "",
    val lastSremRequestId: Int = -1,
    val lastSremIntersectionId: Int = -1,
    val lastSremInboundLaneId: Int = -1,
    val lastSremOutboundLaneId: Int = -1,
    val lastSremUpdatedAtMs: Long = 0L,
    val lastTxSummary: String = "",
    val lastPacketSummary: String = "",
    val lastError: String = "",
) {
    fun summary(): String {
        val pcap = when {
            replaying -> " | PCAP replay"
            pcapRecording -> " | PCAP recording"
            else -> ""
        }
        val cam = if (camEnabled) " | CAM active" else ""
        return "$usbState | MQTT $mqttState$pcap$cam"
    }
}
