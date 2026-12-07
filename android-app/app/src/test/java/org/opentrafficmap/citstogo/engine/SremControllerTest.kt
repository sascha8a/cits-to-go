package org.opentrafficmap.citstogo.engine

import org.junit.Assert.*
import org.junit.Test
import org.opentrafficmap.citstogo.data.SessionCommand
import org.opentrafficmap.citstogo.data.SremPhase
import org.opentrafficmap.citstogo.intersection.IntersectionKey
import org.opentrafficmap.citstogo.intersection.SsemResponseStatus
import org.opentrafficmap.citstogo.intersection.SsemStatus
import org.opentrafficmap.citstogo.srem.SremProfile

class SremControllerTest {
    @Test fun delayedTransportResultDoesNotOverwriteAnIntersectionResponse() {
        val tracker = controller()
        tracker.send(command)
        val id = checkNotNull(tracker.state.value.requestId)
        assertEquals(SremPhase.Queued, tracker.state.value.phase)
        tracker.handleSsemStatus(SsemStatus(
            IntersectionKey(3, 10), 0, null, 123, id, null, 4, 5,
            null, null, null, SsemResponseStatus.Processing, 1_001L,
        ))
        tracker.txResult(id, true)
        assertEquals(SremPhase.Processing, tracker.state.value.phase)
    }

    @Test fun connectionLossCancelsPendingRequestsAndIgnoresTheirLateResults() {
        val tracker = controller()
        tracker.send(command)
        val id = checkNotNull(tracker.state.value.requestId)
        tracker.txResult(id, true)
        assertEquals(SremPhase.Transmitted, tracker.state.value.phase)
        tracker.cancel("Connection lost")
        val canceled = tracker.state.value
        assertEquals(SremPhase.Failed, canceled.phase)
        tracker.txResult(id, true)
        assertEquals(canceled, tracker.state.value)
    }

    @Test fun unansweredTransmissionTimesOutWithoutAUiCollector() {
        val tracker = controller()
        tracker.send(command)
        tracker.txResult(checkNotNull(tracker.state.value.requestId), true)
        tracker.prunePendingSremRequests(16_001)
        assertEquals(SremPhase.TimedOut, tracker.state.value.phase)
    }

    @Test fun approvalIsRequiredBeforeEncodingOrQueueing() {
        val tracker = SremController(
            connected = { true }, hasTxApproval = { false }, stationId = { 123 },
            encode = { error("must not encode") }, transmit = { _, _ -> error("must not queue") },
            lastError = { "" }, publishStatus = {}, reportError = {}, nowMs = { 1_000 },
        )
        tracker.send(command)
        assertEquals(SremPhase.Failed, tracker.state.value.phase)
        assertNull(tracker.state.value.requestId)
    }

    @Test fun aRequestIsBlockedWithoutATransmittablePosition() {
        val tracker = SremController(
            connected = { true }, hasTxApproval = { true }, stationId = { 123 },
            encode = { error("must not encode") }, transmit = { _, _ -> error("must not queue") },
            lastError = { "" }, publishStatus = {}, reportError = {}, nowMs = { 1_000 }, hasPosition = { false },
        )
        tracker.send(command)
        assertEquals(SremPhase.Failed, tracker.state.value.phase)
    }

    private fun controller() = SremController(
        connected = { true }, hasTxApproval = { true }, stationId = { 123 },
        encode = { byteArrayOf(1) }, transmit = { _, _ -> true },
        lastError = { "" }, publishStatus = {}, reportError = {}, nowMs = { 1_000 },
    )

    private val command = SessionCommand.SendSrem(
        region = 3, intersectionId = 10, inboundLaneId = 4, outboundLaneId = 5,
        latitudeE7 = 0, longitudeE7 = 0, positionTimeMs = 1_000, packageRequestTimeMs = 1_000,
        heading = 0, positionAccurate = true, profileCode = SremProfile.PEDESTRIAN.preferenceCode,
    )
}
