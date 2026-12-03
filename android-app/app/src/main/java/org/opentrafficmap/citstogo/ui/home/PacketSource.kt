package org.opentrafficmap.citstogo.ui.home

import org.opentrafficmap.citstogo.data.SourceState
import org.opentrafficmap.citstogo.transport.ConnectionMode

/**
 * Where the home page takes packets from: a live receiver over one of the [ConnectionMode] transports, or a PCAP
 * replay. A UI choice: the transport layer only ever sees [connectionMode].
 */
internal enum class PacketSource(val connectionMode: ConnectionMode?) {
    USB(ConnectionMode.USB),
    BLUETOOTH(ConnectionMode.BLUETOOTH),
    PCAP(null),
    ;

    companion object {
        fun of(mode: ConnectionMode): PacketSource = when (mode) {
            ConnectionMode.USB -> USB
            ConnectionMode.BLUETOOTH -> BLUETOOTH
        }

        /**
         * The source to show as selected: the running one while a capture or replay is active, so a plug-in
         * auto-connect shows its transport, otherwise the one the user picked.
         */
        fun selected(source: SourceState, connectionMode: ConnectionMode, replaySelected: Boolean): PacketSource =
            when {
                source is SourceState.Live -> of(source.intent.mode)
                source.replaying -> PCAP
                replaySelected -> PCAP
                else -> of(connectionMode)
            }
    }
}
