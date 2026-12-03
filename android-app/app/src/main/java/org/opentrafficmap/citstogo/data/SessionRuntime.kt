package org.opentrafficmap.citstogo.data

import org.opentrafficmap.citstogo.transport.BleDebugParameters
import org.opentrafficmap.citstogo.intersection.IntersectionDiagnostics
import org.opentrafficmap.citstogo.protocol.FirmwareStatistics

/** Immutable projection of one coordinator commit. No resource handles or presentation strings. */
data class SessionRuntime(
    val source: SourceState = SourceState.Idle,
    val recording: RecordingState = RecordingState(),
    val publisher: PublisherState = PublisherState(),
    val capture: CaptureMetrics = CaptureMetrics(),
    val tx: TransmissionState = TransmissionState(),
    val srem: SremState = SremState(),
    val nodeId: String = "",
    val lastError: String = "",
    val transportClosing: Boolean = false,
) {
    /** Exclusive device operations must wait even after capture stops accepting frames. */
    val receiverBusy get() = source.active || transportClosing
}

data class CaptureMetrics(
    val packets: Long = 0,
    val replayPackets: Long = 0,
    val discoveredDevices: Long = 0,
    val truncated: Long = 0,
    val transportDropped: Long = 0,
    val observationDropped: Long = 0,
    val protocolErrors: Long = 0,
    val firmwareStatistics: FirmwareStatistics? = null,
    val bleDebugParameters: BleDebugParameters? = null,
    val intersectionDiagnostics: IntersectionDiagnostics? = null,
    val lastPacketSummary: String = "",
)

data class TransmissionState(
    val requested: Long = 0,
    val successful: Long = 0,
    val failed: Long = 0,
    val cam: CamPhase = CamPhase.Disabled,
    val camSent: Long = 0,
    val lastSummary: String = "",
) {
    val camEnabled get() = cam != CamPhase.Disabled
}

enum class CamPhase(override val status: NodeStatus) : NodePhase {
    Disabled(NodeStatus.Idle), AwaitingLocation(NodeStatus.Starting), Broadcasting(NodeStatus.Running),
}

enum class SremPhase {
    Idle, Queued, Transmitted, Acknowledged, Processing, WatchOtherTraffic,
    Granted, Rejected, UnknownResponse, Failed, TimedOut,
}

data class SremState(
    val phase: SremPhase = SremPhase.Idle,
    val summary: String = "",
    val requestId: Int? = null,
    val intersectionId: Int? = null,
    val inboundLaneId: Int? = null,
    val outboundLaneId: Int? = null,
    val updatedAtMs: Long = 0,
    val region: Int? = null,
)
