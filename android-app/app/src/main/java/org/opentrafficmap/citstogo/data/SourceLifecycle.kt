package org.opentrafficmap.citstogo.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.opentrafficmap.citstogo.transport.ConnectionMode
import org.opentrafficmap.citstogo.transport.LinkFailure

data class CaptureIntent(val mode: ConnectionMode, val automatic: Boolean)

sealed interface LinkState : NodePhase {
    data object WaitingForDevice : LinkState { override val status get() = NodeStatus.Starting }
    /** [device] is the USB device awaiting permission; null for Bluetooth. */
    data class WaitingForPermission(val device: String? = null) : LinkState { override val status get() = NodeStatus.Starting }
    data class Opening(val attempt: Long) : LinkState { override val status get() = NodeStatus.Starting }
    /** The port is open. [verified] once a valid CTG frame proved there is a receiver behind it. */
    data class Connected(val attempt: Long, val description: String, val verified: Boolean = false) : LinkState {
        override val status get() = NodeStatus.Running
    }
    /** An attempt failed and the link is polled again until [giveUpAtElapsedMs]; null means it keeps trying. */
    data class Retry(val cause: LinkFailure, val detail: String, val giveUpAtElapsedMs: Long?) : LinkState {
        override val status get() = NodeStatus.Degraded
    }
    /** Gave up. The capture stays requested, so a plug-in or "Retry now" can resume it. */
    data class Failed(val cause: LinkFailure, val detail: String) : LinkState { override val status get() = NodeStatus.Failed }
}

enum class ReplayPhase(override val status: NodeStatus) : NodePhase {
    Opening(NodeStatus.Starting), Playing(NodeStatus.Running), Complete(NodeStatus.Idle), Failed(NodeStatus.Failed),
}

sealed interface SourceState {
    data object Idle : SourceState
    data class Live(val intent: CaptureIntent, val link: LinkState) : SourceState
    data class Replay(val generation: Long, val phase: ReplayPhase) : SourceState

    val replaying: Boolean get() = this is Replay && (phase == ReplayPhase.Opening || phase == ReplayPhase.Playing)
    val active: Boolean get() = this is Live || replaying
    val connected: Boolean get() = this is Live && link is LinkState.Connected
    val shouldStopAfterUnplug: Boolean
        get() = this is Live && intent.mode == ConnectionMode.USB && intent.automatic &&
            (link is LinkState.WaitingForDevice || link is LinkState.Retry || link is LinkState.Failed)
}

/** All transitions are invoked by the session coordinator. Closing an attempt invalidates its events. */
internal class SourceLifecycle {
    private val logger = java.util.logging.Logger.getLogger("org.opentrafficmap.citstogo.Source")
    private val current = MutableStateFlow<SourceState>(SourceState.Idle)
    val state = current.asStateFlow()
    val live get() = current.value as? SourceState.Live

    fun start(intent: CaptureIntent) { move(SourceState.Live(intent, LinkState.WaitingForDevice)) }
    fun waiting(link: LinkState) {
        require(link !is LinkState.Opening && link !is LinkState.Connected)
        live?.let { move(it.copy(link = link)) }
    }
    fun opening(attempt: Long) {
        val source = checkNotNull(live)
        move(source.copy(link = LinkState.Opening(attempt)))
    }
    fun connected(attempt: Long, description: String): Boolean {
        val source = live ?: return false
        if (source.link != LinkState.Opening(attempt)) return false
        move(source.copy(link = LinkState.Connected(attempt, description)))
        return true
    }
    fun verified(attempt: Long): Boolean {
        val source = live ?: return false
        val link = source.link as? LinkState.Connected ?: return false
        if (link.attempt != attempt || link.verified) return false
        move(source.copy(link = link.copy(verified = true)))
        return true
    }
    fun replay(generation: Long) { move(SourceState.Replay(generation, ReplayPhase.Opening)) }
    fun replayPhase(generation: Long, phase: ReplayPhase): Boolean {
        val source = current.value as? SourceState.Replay ?: return false
        if (source.generation != generation || !source.replaying) return false
        if (phase == ReplayPhase.Opening || phase == ReplayPhase.Playing && source.phase != ReplayPhase.Opening) return false
        move(source.copy(phase = phase))
        return true
    }
    fun stop() { move(SourceState.Idle) }

    private fun move(next: SourceState) {
        if (next == current.value) return
        logger.info("Source: ${current.value} -> $next")
        current.value = next
    }
}
