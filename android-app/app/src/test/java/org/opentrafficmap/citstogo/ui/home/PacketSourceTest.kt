package org.opentrafficmap.citstogo.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test
import org.opentrafficmap.citstogo.data.CaptureIntent
import org.opentrafficmap.citstogo.data.LinkState
import org.opentrafficmap.citstogo.data.ReplayPhase
import org.opentrafficmap.citstogo.data.SourceState
import org.opentrafficmap.citstogo.transport.ConnectionMode

class PacketSourceTest {
    @Test
    fun idleShowsThePickedSource() {
        assertEquals(PacketSource.USB, PacketSource.selected(SourceState.Idle, ConnectionMode.USB, replaySelected = false))
        assertEquals(PacketSource.BLUETOOTH, PacketSource.selected(SourceState.Idle, ConnectionMode.BLUETOOTH, replaySelected = false))
        assertEquals(PacketSource.PCAP, PacketSource.selected(SourceState.Idle, ConnectionMode.BLUETOOTH, replaySelected = true))
    }

    @Test
    fun liveCaptureShowsItsTransportEvenWhenPcapIsPicked() {
        val live = SourceState.Live(CaptureIntent(ConnectionMode.USB, automatic = true), LinkState.WaitingForDevice)
        assertEquals(PacketSource.USB, PacketSource.selected(live, ConnectionMode.BLUETOOTH, replaySelected = true))
    }

    @Test
    fun runningReplayShowsPcap() {
        listOf(ReplayPhase.Opening, ReplayPhase.Playing).forEach { phase ->
            assertEquals(PacketSource.PCAP, PacketSource.selected(SourceState.Replay(1, phase), ConnectionMode.USB, replaySelected = false))
        }
    }

    @Test
    fun finishedReplayFallsBackToThePickedSource() {
        listOf(ReplayPhase.Complete, ReplayPhase.Failed).forEach { phase ->
            val replay = SourceState.Replay(1, phase)
            assertEquals(PacketSource.PCAP, PacketSource.selected(replay, ConnectionMode.USB, replaySelected = true))
            assertEquals(PacketSource.USB, PacketSource.selected(replay, ConnectionMode.USB, replaySelected = false))
        }
    }

    @Test
    fun everyTransportMapsToASource() {
        ConnectionMode.entries.forEach { mode -> assertEquals(mode, PacketSource.of(mode).connectionMode) }
    }
}
