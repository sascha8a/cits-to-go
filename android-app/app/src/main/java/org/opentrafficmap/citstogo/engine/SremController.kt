package org.opentrafficmap.citstogo.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.opentrafficmap.citstogo.data.*
import org.opentrafficmap.citstogo.intersection.*
import org.opentrafficmap.citstogo.protocol.ItsPacket
import org.opentrafficmap.citstogo.protocol.ItsPacketType
import org.opentrafficmap.citstogo.srem.*

/** Coordinator-confined request tracking. A transport replacement cannot inherit pending requests. */
internal class SremController(
    private val connected: () -> Boolean,
    private val hasTxApproval: () -> Boolean,
    private val stationId: () -> Long,
    private val encode: (SremRequest) -> ByteArray,
    private val transmit: (ByteArray, Int) -> Boolean,
    private val lastError: () -> String,
    private val publishStatus: (String) -> Unit,
    private val reportError: (String) -> Unit,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** Whether the GNSS node has a position that may be transmitted right now. */
    private val hasPosition: () -> Boolean = { true },
) {
    private val current = MutableStateFlow(SremState())
    val state = current.asStateFlow()
    private var nextSremRequestId = 1L
    private var nextSremSequenceNumber = 1L
    private val pendingSremRequests = mutableMapOf<Int, PendingSremRequest>()

    fun txResult(id: Int, successful: Boolean) {
        val request = pendingSremRequests[id] ?: return
        if (request.phase != SremPhase.Queued) return
        request.phase = if (successful) SremPhase.Transmitted else SremPhase.Failed
        if (!successful) pendingSremRequests.remove(id)
        current.value = SremState(
            phase = request.phase,
            summary = if (successful) "SREM transmitted for request $id" else "SREM transmit failed for request $id",
            requestId = id, intersectionId = request.intersectionId, inboundLaneId = request.inboundLaneId,
            outboundLaneId = request.outboundLaneId, updatedAtMs = nowMs(), region = request.region,
        )
    }

    fun cancel(reason: String) {
        if (current.value.requestId in pendingSremRequests) {
            current.value = current.value.copy(phase = SremPhase.Failed, summary = reason, updatedAtMs = nowMs())
        }
        pendingSremRequests.clear()
    }

    fun observe(its: ItsPacket) {
        try {
            if (its.messageId == ItsPacketType.SSEM.messageId) {
                SsemDecoder.decode(its, nowMs()).forEach(::handleSsemStatus)
            }
        } catch (_: Exception) { /* Unsupported optional SSEM branches must not affect capture. */ }
    }

    internal fun handleSsemStatus(ssem: SsemStatus) {
        prunePendingSremRequests()
        val pending = matchingSremRequest(ssem) ?: return
        val state = when (ssem.responseStatus) {
            SsemResponseStatus.Granted -> SremPhase.Granted
            SsemResponseStatus.Rejected,
            SsemResponseStatus.MaxPresence,
            SsemResponseStatus.ReserviceLocked -> SremPhase.Rejected
            SsemResponseStatus.Processing -> SremPhase.Processing
            SsemResponseStatus.Requested -> SremPhase.Acknowledged
            SsemResponseStatus.WatchOtherTraffic -> SremPhase.WatchOtherTraffic
            SsemResponseStatus.Unknown,
            SsemResponseStatus.Unsupported -> SremPhase.UnknownResponse
        }
        pending.phase = state
        current.value = SremState(
            phase = state,
            summary = "SSEM ${ssem.responseStatus.label.lowercase()} for request ${pending.requestId}",
            requestId = pending.requestId,
            intersectionId = pending.intersectionId,
            inboundLaneId = pending.inboundLaneId,
            outboundLaneId = pending.outboundLaneId,
            updatedAtMs = ssem.receivedAtMs,
            region = pending.region,
        )
        if (state in setOf(SremPhase.Granted, SremPhase.Rejected)) {
            pendingSremRequests.remove(pending.requestId)
        }
        if (state == SremPhase.Rejected) reportError(current.value.summary) else publishStatus(current.value.summary)
    }

    private fun matchingSremRequest(ssem: SsemStatus): PendingSremRequest? {
        ssem.requestId?.let { requestId ->
            pendingSremRequests[requestId]?.takeIf { it.matches(ssem, requireLaneMatch = false) }?.let {
                return it
            }
        }
        return pendingSremRequests.values
            .filter { it.matches(ssem, requireLaneMatch = true) }
            .maxByOrNull { it.sentAtMs }
    }

    fun prunePendingSremRequests(nowMs: Long = this.nowMs()) {
        val latest = current.value
        if (latest.phase == SremPhase.Transmitted && nowMs - latest.updatedAtMs > RESPONSE_TIMEOUT_MS) {
            current.value = latest.copy(phase = SremPhase.TimedOut, summary = "No response from the intersection")
        }
        pendingSremRequests.entries.removeAll { (_, request) ->
            nowMs - request.sentAtMs > PENDING_SREM_MAX_AGE_MS
        }
    }

    fun send(command: SessionCommand.SendSrem) {
        val nowMs = nowMs()
        if (!hasTxApproval()) {
            current.value = SremState(
                phase = SremPhase.Failed,
                summary = "SREM blocked: TX approval required",
                updatedAtMs = nowMs,
            )
            reportError("TX approval is required before SREM")
            return
        }
        if (!connected()) {
            current.value = SremState(
                phase = SremPhase.Failed,
                summary = "SREM blocked: USB disconnected",
                updatedAtMs = nowMs,
            )
            reportError("SREM requires a connected USB device")
            return
        }

        val intersectionId = command.intersectionId
        val inboundLaneId = command.inboundLaneId
        val outboundLaneId = command.outboundLaneId
        val latitude = command.latitudeE7
        val longitude = command.longitudeE7
        val positionTimeMs = command.positionTimeMs
        val packageRequestTimeMs = command.packageRequestTimeMs
        val heading = command.heading
        val positionAccurate = command.positionAccurate
        val profileCode = command.profileCode
        val profile = SremProfile.entries.firstOrNull { it.preferenceCode == profileCode }
        val region = command.region
        if (
            intersectionId !in 0..65_535 ||
            inboundLaneId !in 0..255 ||
            outboundLaneId !in 0..255 ||
            latitude !in -900_000_000..900_000_000 ||
            longitude !in -1_800_000_000..1_800_000_000 ||
            heading !in 0..3_600 ||
            profile == null ||
            positionTimeMs !in (nowMs - MAX_LOCATION_AGE_MS)..(nowMs + 1_000L) ||
            !hasPosition() ||
            packageRequestTimeMs !in (nowMs - 1_000L)..(nowMs + MAX_SREM_ETA_MS + 1_000L)
        ) {
            current.value = SremState(
                phase = SremPhase.Failed,
                summary = "SREM blocked: invalid request context",
                updatedAtMs = nowMs,
            )
            reportError("SREM requires a valid intersection, lane pair, and fresh location")
            return
        }

        prunePendingSremRequests(nowMs)
        val requestId = (1..255).firstNotNullOfOrNull {
            val id = ((nextSremRequestId++ - 1) % 255 + 1).toInt()
            id.takeUnless(pendingSremRequests::containsKey)
        } ?: run { reportError("SREM request IDs exhausted"); return }
        val sequenceNumber = (nextSremSequenceNumber++ % 128).toInt()
        val request = SremRequest(
            region = region,
            intersectionId = intersectionId,
            requestId = requestId,
            sequenceNumber = sequenceNumber,
            inboundLaneId = inboundLaneId,
            outboundLaneId = outboundLaneId,
            position = SremPosition(latitude, longitude, heading, positionAccurate),
            nowUnixMs = nowMs,
            profile = profile,
            packageRequestUnixMs = packageRequestTimeMs,
        )
        val packet = try {
            encode(request)
        } catch (e: Exception) {
            current.value = SremState(
                phase = SremPhase.Failed,
                summary = "SREM encode failed",
                updatedAtMs = nowMs,
            )
            reportError("SREM encode failed: ${e.message}")
            return
        }

        current.value = SremState(
            phase = SremPhase.Queued,
            summary = "SREM queued for lane $inboundLaneId -> $outboundLaneId",
            requestId = requestId,
            intersectionId = intersectionId,
            inboundLaneId = inboundLaneId,
            outboundLaneId = outboundLaneId,
            updatedAtMs = nowMs,
            region = region,
        )
        pendingSremRequests[requestId] = PendingSremRequest(
            requestId = requestId,
            sequenceNumber = sequenceNumber,
            stationId = stationId(),
            region = region,
            intersectionId = intersectionId,
            inboundLaneId = inboundLaneId,
            outboundLaneId = outboundLaneId,
            sentAtMs = nowMs,
        )
        if (transmit(packet, requestId)) {
            publishStatus("SREM queued")
        } else {
            pendingSremRequests.remove(requestId)
            current.value = current.value.copy(
                phase = SremPhase.Failed,
                summary = lastError().ifBlank { "SREM queue failed" },
                updatedAtMs = this.nowMs(),
            )
            reportError(current.value.summary)
        }
    }

    private data class PendingSremRequest(
        val requestId: Int,
        val sequenceNumber: Int,
        val stationId: Long,
        val region: Int?,
        val intersectionId: Int,
        val inboundLaneId: Int,
        val outboundLaneId: Int,
        val sentAtMs: Long,
        var phase: SremPhase = SremPhase.Queued,
    ) {
        fun matches(ssem: SsemStatus, requireLaneMatch: Boolean): Boolean {
            if (ssem.requesterStationId != null && ssem.requesterStationId != stationId) return false
            if (ssem.requestId != null && ssem.requestId != requestId) return false
            if (ssem.requestSequenceNumber != null && ssem.requestSequenceNumber != sequenceNumber) return false
            if (ssem.intersectionKey.id != intersectionId) return false
            if (ssem.intersectionKey.region != null && region != null && ssem.intersectionKey.region != region) return false
            if (requireLaneMatch || ssem.inboundLaneId != null) {
                if (ssem.inboundLaneId != null && ssem.inboundLaneId != inboundLaneId) return false
            }
            if (requireLaneMatch || ssem.outboundLaneId != null) {
                if (ssem.outboundLaneId != null && ssem.outboundLaneId != outboundLaneId) return false
            }
            return true
        }
    }

    private companion object {
        const val MAX_LOCATION_AGE_MS = 5_000L
        const val MAX_SREM_ETA_MS = 60_000L
        const val PENDING_SREM_MAX_AGE_MS = 60_000L
        const val RESPONSE_TIMEOUT_MS = 15_000L
    }
}
