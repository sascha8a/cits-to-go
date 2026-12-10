package org.opentrafficmap.citstogo.engine

import org.junit.Assert.*
import org.junit.Test
import org.opentrafficmap.citstogo.transport.ConnectionMode
import org.opentrafficmap.citstogo.transport.LinkFailure
import org.opentrafficmap.citstogo.data.*

class SessionLifecycleTest {
    @Test fun stoppingDuringOpenRejectsTheLateReadyEvent() {
        val source = SourceLifecycle()
        source.start(CaptureIntent(ConnectionMode.USB, automatic = false))
        source.waiting(LinkState.WaitingForPermission("usb"))
        source.opening(1)
        source.stop()
        assertFalse(source.connected(1, "stale receiver"))
        assertEquals(SourceState.Idle, source.state.value)

        source.start(CaptureIntent(ConnectionMode.BLUETOOTH, automatic = false))
        source.opening(2)
        assertFalse(source.connected(1, "stale receiver"))
        assertTrue(source.connected(2, "replacement"))
        assertTrue(source.state.value.connected)
    }

    @Test fun replayCompletionCannotStopAReplacementSource() {
        val source = SourceLifecycle()
        source.replay(1)
        assertTrue(source.replayPhase(1, ReplayPhase.Playing))
        assertFalse(source.replayPhase(1, ReplayPhase.Opening))
        source.start(CaptureIntent(ConnectionMode.USB, automatic = false))
        source.opening(2)
        assertFalse(source.replayPhase(1, ReplayPhase.Complete))
        assertEquals(LinkState.Opening(2), source.live?.link)
    }

    @Test fun replayFailureIsAnObservableTerminalStateAndNotActiveWork() {
        val source = SourceLifecycle()
        source.replay(1)
        assertTrue(source.replayPhase(1, ReplayPhase.Failed))
        assertFalse(source.replayPhase(1, ReplayPhase.Playing))
        assertFalse(source.state.value.active)
        assertEquals(SourceState.Replay(1, ReplayPhase.Failed), source.state.value)
    }

    @Test fun unplugKeepsManualCaptureRequestedButOnlyAutomaticCaptureCanTimeOut() {
        val source = SourceLifecycle()
        for (automatic in listOf(false, true)) {
            source.start(CaptureIntent(ConnectionMode.USB, automatic))
            source.opening(1)
            source.connected(1, "Receiver")
            source.waiting(LinkState.WaitingForDevice)
            assertTrue(source.state.value.active)
            assertFalse(source.state.value.connected)
            assertEquals(automatic, source.state.value.shouldStopAfterUnplug)
            source.opening(2)
            assertFalse(source.state.value.shouldStopAfterUnplug)
        }
    }

    @Test fun onlyTheCurrentOpenPortCanBecomeVerifiedAndOnlyOnce() {
        val source = SourceLifecycle()
        source.start(CaptureIntent(ConnectionMode.USB, automatic = false))
        source.opening(1)
        assertFalse(source.verified(1))
        source.connected(1, "Receiver")
        assertTrue(source.state.value.connected)
        assertFalse(source.verified(2))
        assertTrue(source.verified(1))
        assertFalse(source.verified(1))
        assertEquals(LinkState.Connected(1, "Receiver", verified = true), source.live?.link)
    }

    @Test fun givingUpKeepsTheCaptureRequestedAndEndsOnlyAnAutomaticOneAfterUnplug() {
        val source = SourceLifecycle()
        for (automatic in listOf(false, true)) {
            source.start(CaptureIntent(ConnectionMode.USB, automatic))
            source.waiting(LinkState.Failed(LinkFailure.NoDevice, "gone"))
            assertTrue(source.state.value.active)
            assertFalse(source.state.value.connected)
            assertEquals(automatic, source.state.value.shouldStopAfterUnplug)
        }
    }

    @Test fun hostSeparatesForegroundAndWakeLockFromFinalization() {
        val waiting = SourceState.Live(CaptureIntent(ConnectionMode.USB, false), LinkState.WaitingForPermission())
        val connected = waiting.copy(link = LinkState.Connected(1, "Receiver"))
        assertEquals(HostPolicy(ForegroundWork.None, false, false), HostPolicy.forSession(SourceState.Idle, false, false, false))
        assertEquals(HostPolicy(ForegroundWork.None, false, true), HostPolicy.forSession(SourceState.Idle, false, false, true))
        assertEquals(HostPolicy(ForegroundWork.None, false, true), HostPolicy.forSession(waiting, false, false, false))
        assertEquals(HostPolicy(ForegroundWork.ConnectedDevice, false, true), HostPolicy.forSession(waiting, true, false, false))
        assertEquals(HostPolicy(ForegroundWork.LocationAndDevice, true, true), HostPolicy.forSession(connected, true, true, false))
        assertEquals(HostPolicy(ForegroundWork.Replay, true, true),
            HostPolicy.forSession(SourceState.Replay(2, ReplayPhase.Opening), false, false, false))
    }

    @Test fun positionRecordingKeepsLocationAndSensorsAliveInTheBackground() {
        val connected = SourceState.Live(CaptureIntent(ConnectionMode.USB, false), LinkState.Connected(1, "Receiver"))
        assertEquals(HostPolicy(ForegroundWork.Location, true, true),
            HostPolicy.forSession(SourceState.Idle, false, false, false, positionRecording = true))
        assertEquals(HostPolicy(ForegroundWork.LocationAndDevice, true, true),
            HostPolicy.forSession(connected, true, false, false, positionRecording = true))
        assertEquals(HostPolicy(ForegroundWork.ConnectedDevice, true, true),
            HostPolicy.forSession(connected, true, false, false))
    }

    @Test fun recorderReplacementCanOpenWhilePreviousWriterIsFinalizing() {
        val recording = RecordingState(
            currentWriter = RecorderState(WriterPhase.Opening),
            finalizingWriters = listOf(RecorderState(WriterPhase.Finalizing, written = 24)),
        )
        assertTrue(recording.canStop)
        assertEquals(WriterPhase.Opening, recording.writer.phase)
        assertEquals(24L, recording.finalizingWriters.single().written)
        assertFalse(recording.copy(currentWriter = null).canStop)
        assertTrue(RecordingState(armed = true).canStop)
    }
}
