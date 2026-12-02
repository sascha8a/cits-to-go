package org.opentrafficmap.citstogo.data

enum class WriterPhase { Opening, Recording, Finalizing, Stopped, Failed }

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

enum class BrokerPhase { Disabled, Connecting, Connected, Reconnecting }
enum class ForwardingPolicy { Disabled, Live, Replay }

data class PublisherState(
    val phase: BrokerPhase = BrokerPhase.Disabled,
    val published: Long = 0,
    val queued: Long = 0,
    val dropped: Long = 0,
    val error: String? = null,
    val forwarding: ForwardingPolicy = ForwardingPolicy.Disabled,
)
