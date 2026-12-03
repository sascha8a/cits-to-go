package org.opentrafficmap.citstogo.data

enum class WriterPhase(override val status: NodeStatus) : NodePhase {
    Opening(NodeStatus.Starting), Recording(NodeStatus.Running), Finalizing(NodeStatus.Running),
    Stopped(NodeStatus.Idle), Failed(NodeStatus.Failed),
}

data class RecorderState(
    val phase: WriterPhase = WriterPhase.Stopped,
    val written: Long = 0,
    val dropped: Long = 0,
    val error: String? = null,
) {
    val active get() = phase == WriterPhase.Opening || phase == WriterPhase.Recording
}

data class RecordingState(
    val armed: Boolean = false,
    val currentWriter: RecorderState? = null,
    val finalizingWriters: List<RecorderState> = emptyList(),
    val lastResult: RecorderState = RecorderState(),
) {
    val writer get() = currentWriter ?: finalizingWriters.lastOrNull() ?: lastResult
    val canStop get() = armed || currentWriter?.active == true
}

enum class BrokerPhase(override val status: NodeStatus) : NodePhase {
    Disabled(NodeStatus.Idle), Connecting(NodeStatus.Starting), Connected(NodeStatus.Running),
    Reconnecting(NodeStatus.Degraded),
}
enum class ForwardingPolicy { Disabled, Live, Replay }

data class PublisherState(
    val phase: BrokerPhase = BrokerPhase.Disabled,
    val published: Long = 0,
    val queued: Long = 0,
    val dropped: Long = 0,
    val error: String? = null,
    val forwarding: ForwardingPolicy = ForwardingPolicy.Disabled,
)
