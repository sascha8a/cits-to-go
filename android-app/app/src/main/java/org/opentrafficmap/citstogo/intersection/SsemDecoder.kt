package org.opentrafficmap.citstogo.intersection

import org.opentrafficmap.citstogo.protocol.ItsPacket
import org.opentrafficmap.citstogo.protocol.uper.UperDecodeException
import org.opentrafficmap.citstogo.protocol.uper.UperBitReader
import org.opentrafficmap.citstogo.protocol.ItsPacketType

object SsemDecoder {
    const val BTP_PORT_SSEM = 2008

    fun decode(packet: ItsPacket, receivedAtMs: Long): List<SsemStatus> {
        if (packet.protocolVersion != 2 || packet.messageId != ItsPacketType.SSEM.messageId) return emptyList()
        val reader = UperBitReader(packet.payload, packet.bodyOffset)
        return reader.signalStatusMessage(receivedAtMs)
    }

    private fun UperBitReader.signalStatusMessage(receivedAtMs: Long): List<SsemStatus> {
        val hasExtension = bit()
        if (hasExtension) throw UperDecodeException("SignalStatusMessage extensions are not supported")
        val hasTimeStamp = bit()
        val hasSequenceNumber = bit()
        val hasRegional = bit()
        if (hasTimeStamp) constrained(0, 527_040)
        val second = constrained(0, 65_535).toInt()
        val messageSequenceNumber = if (hasSequenceNumber) constrained(0, 127).toInt() else null
        val statuses = List(sequenceLength(1, 32)) {
            signalStatus(receivedAtMs, messageSequenceNumber, second)
        }.flatten()
        if (hasRegional) skipRegionalExtensions()
        return statuses
    }

    private fun UperBitReader.signalStatus(
        receivedAtMs: Long,
        messageSequenceNumber: Int?,
        messageSecond: Int,
    ): List<SsemStatus> {
        val hasExtension = bit()
        if (hasExtension) throw UperDecodeException("SignalStatus extensions are not supported")
        val hasRegional = bit()
        val intersectionSequenceNumber = constrained(0, 127).toInt()
        val key = intersectionReferenceId()
        val packages = List(sequenceLength(1, 32)) {
            signalStatusPackage(
                intersectionKey = key,
                intersectionSequenceNumber = intersectionSequenceNumber,
                messageSequenceNumber = messageSequenceNumber,
                fallbackSecond = messageSecond,
                receivedAtMs = receivedAtMs,
            )
        }
        if (hasRegional) skipRegionalExtensions()
        return packages
    }

    private fun UperBitReader.signalStatusPackage(
        intersectionKey: IntersectionKey,
        intersectionSequenceNumber: Int,
        messageSequenceNumber: Int?,
        fallbackSecond: Int,
        receivedAtMs: Long,
    ): SsemStatus {
        val hasExtension = bit()
        if (hasExtension) throw UperDecodeException("SignalStatusPackage extensions are not supported")
        val hasRequester = bit()
        val hasOutbound = bit()
        val hasMinute = bit()
        val hasSecond = bit()
        val hasDuration = bit()
        val hasRegional = bit()
        val requester = if (hasRequester) signalRequesterInfo() else null
        val inbound = intersectionAccessPoint()
        val outbound = if (hasOutbound) intersectionAccessPoint() else null
        val minute = if (hasMinute) constrained(0, 527_040).toInt() else null
        val second = if (hasSecond) constrained(0, 65_535).toInt() else fallbackSecond
        val duration = if (hasDuration) constrained(0, 65_535).toInt() else null
        val responseStatus = SsemResponseStatus.fromCode(enumerated(rootValues = 8, extensible = true))
        if (hasRegional) skipRegionalExtensions()
        return SsemStatus(
            intersectionKey = intersectionKey,
            intersectionSequenceNumber = intersectionSequenceNumber,
            messageSequenceNumber = messageSequenceNumber,
            requesterStationId = requester?.stationId,
            requestId = requester?.requestId,
            requestSequenceNumber = requester?.sequenceNumber,
            inboundLaneId = inbound.laneId,
            outboundLaneId = outbound?.laneId,
            minute = minute,
            second = second,
            duration = duration,
            responseStatus = responseStatus,
            receivedAtMs = receivedAtMs,
        )
    }

    private data class RequesterInfo(
        val stationId: Long?,
        val requestId: Int,
        val sequenceNumber: Int,
    )

    private fun UperBitReader.signalRequesterInfo(): RequesterInfo {
        val hasExtension = bit()
        if (hasExtension) throw UperDecodeException("SignalRequesterInfo extensions are not supported")
        val hasRole = bit()
        val hasTypeData = bit()
        val stationId = vehicleId()
        val requestId = constrained(0, 255).toInt()
        val sequenceNumber = constrained(0, 127).toInt()
        if (hasRole) skipBasicVehicleRole()
        if (hasTypeData) skipRequestorType()
        return RequesterInfo(stationId, requestId, sequenceNumber)
    }

    /**
     * Skips a `RequestorType`, which the C-Roads profile makes mandatory in `SignalRequesterInfo`: role, then the
     * optional subrole, importance level, ISO 3833 type, HPMS type and a single regional extension.
     */
    private fun UperBitReader.skipRequestorType() {
        val hasExtension = bit()
        val hasSubrole = bit()
        val hasRequest = bit()
        val hasIso3883 = bit()
        val hasHpmsType = bit()
        val hasRegional = bit()
        skipBasicVehicleRole()
        if (hasSubrole) constrained(0, 15)
        if (hasRequest) constrained(0, 15)
        if (hasIso3883) constrained(0, 255)
        if (hasHpmsType) skipExtensibleEnumerated(rootValues = 16)
        if (hasRegional) {
            // RegionalExtension {{Reg-RequestorType}}: one extension, not a list.
            constrained(0, 255)
            skipOpenType()
        }
        if (hasExtension) skipExtensionAdditions()
    }

    /** `BasicVehicleRole` has 23 root values; `tram (23)` and later values follow the extension marker. */
    private fun UperBitReader.skipBasicVehicleRole() {
        skipExtensibleEnumerated(rootValues = 23)
    }

    /** Skips an extensible ENUMERATED value, including values after the extension marker. */
    private fun UperBitReader.skipExtensibleEnumerated(rootValues: Int) {
        if (bit() == false) {
            constrained(0, rootValues - 1L)
            return
        }
        // The index among the extension values, as a normally small non-negative whole number.
        if (bit() == false) skipBits(6) else skipOctets(lengthDeterminant())
    }

    private fun UperBitReader.vehicleId(): Long? {
        return when (choiceIndex(rootChoices = 2, extensible = false)) {
            0 -> {
                skipBits(32)
                null
            }
            1 -> constrained(0, 0xffff_ffffL)
            else -> null
        }
    }

    private data class AccessPoint(val laneId: Int?)

    private fun UperBitReader.intersectionAccessPoint(): AccessPoint {
        return when (choiceIndex(rootChoices = 3, extensible = true)) {
            0 -> AccessPoint(constrained(0, 255).toInt())
            1 -> {
                constrained(0, 15)
                AccessPoint(null)
            }
            2 -> {
                constrained(0, 255)
                AccessPoint(null)
            }
            else -> throw UperDecodeException("Unsupported IntersectionAccessPoint choice")
        }
    }

    private fun UperBitReader.intersectionReferenceId(): IntersectionKey {
        val hasRegion = bit()
        val region = if (hasRegion) constrained(0, 65_535).toInt() else null
        val id = constrained(0, 65_535).toInt()
        return IntersectionKey(region, id)
    }
}

