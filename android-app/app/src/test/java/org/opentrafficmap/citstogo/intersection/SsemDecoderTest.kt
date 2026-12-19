package org.opentrafficmap.citstogo.intersection

import org.junit.Assert.assertEquals
import org.junit.Test
import org.opentrafficmap.citstogo.packet.TestFrames.shbFrame
import org.opentrafficmap.citstogo.packet.Tshark
import org.opentrafficmap.citstogo.protocol.ItsFrameExtractor
import org.opentrafficmap.citstogo.protocol.ItsPacket
import org.opentrafficmap.citstogo.protocol.ItsPacketType
import org.opentrafficmap.citstogo.protocol.uper.UperBitWriter

class SsemDecoderTest {
    @Test
    fun decodesMinimalGrantedSignalStatus() {
        val packet = ItsPacket(
            destinationPort = SsemDecoder.BTP_PORT_SSEM,
            protocolVersion = 2,
            messageId = ItsPacketType.SSEM.messageId,
            stationId = 0x0000_002a,
            bodyOffset = 6,
            payload = ITS_PDU_HEADER + ssemPayload(),
            sourceLatitude = null,
            sourceLongitude = null,
        )

        val statuses = SsemDecoder.decode(packet, receivedAtMs = 1_000L)

        assertGrantedStatus(statuses)
    }

    @Test
    fun decodesRequesterWithCRoadsTypeData() {
        // C-Roads makes SignalRequesterInfo.typeData mandatory. The roles are tram (23), the first value after the
        // extension marker of BasicVehicleRole, as the app's own Tram SREM sends it.
        val frame = shbFrame(
            ITS_PDU_HEADER + ssemPayload { writeSignalRequesterInfoWithTypeData(it) },
            destinationPort = SsemDecoder.BTP_PORT_SSEM,
        )

        val wireshark = Tshark.fields(
            listOf(frame),
            listOf(
                "_ws.malformed",
                "_ws.col.Protocol",
                "dsrc.requester_element",
                "dsrc.typeData_element",
                "dsrc.role",
                "dsrc.subrole",
                "dsrc.rtRequest",
                "dsrc.iso3883",
                "dsrc.hpmsType",
            ),
        ).single()
        assertEquals("", wireshark.getValue("_ws.malformed"))
        assertEquals("SSEM", wireshark.getValue("_ws.col.Protocol"))
        assertEquals("1", wireshark.getValue("dsrc.requester_element"))
        assertEquals("1", wireshark.getValue("dsrc.typeData_element"))
        assertEquals("23,23", wireshark.getValue("dsrc.role"))
        assertEquals("3", wireshark.getValue("dsrc.subrole"))
        assertEquals("14", wireshark.getValue("dsrc.rtRequest"))
        assertEquals("200", wireshark.getValue("dsrc.iso3883"))
        assertEquals("6", wireshark.getValue("dsrc.hpmsType"))

        val statuses = SsemDecoder.decode(requireNotNull(ItsFrameExtractor.extract(frame)), receivedAtMs = 1_000L)

        assertGrantedStatus(statuses)
    }

    private fun assertGrantedStatus(statuses: List<SsemStatus>) {
        assertEquals(1, statuses.size)
        val status = statuses.first()
        assertEquals(IntersectionKey(43, 1039), status.intersectionKey)
        assertEquals(3, status.intersectionSequenceNumber)
        assertEquals(9, status.messageSequenceNumber)
        assertEquals(0x0102_0304L, status.requesterStationId)
        assertEquals(5, status.requestId)
        assertEquals(27, status.requestSequenceNumber)
        assertEquals(31, status.inboundLaneId)
        assertEquals(16, status.outboundLaneId)
        assertEquals(12_346, status.second)
        assertEquals(SsemResponseStatus.Granted, status.responseStatus)
    }

    private fun ssemPayload(
        writeRequester: (UperBitWriter) -> Unit = { writeSignalRequesterInfo(it) },
    ): ByteArray {
        val out = UperBitWriter()
        // SignalStatusMessage: extension absent; timestamp absent; sequenceNumber present; regional absent.
        out.bit(false)
        out.bit(false)
        out.bit(true)
        out.bit(false)
        out.constrained(12_345, 0, 65_535)
        out.constrained(9, 0, 127)
        out.constrained(1, 1, 32)

        // SignalStatus: extension absent; regional absent.
        out.bit(false)
        out.bit(false)
        out.constrained(3, 0, 127)
        writeIntersectionReferenceId(out, 43, 1039)
        out.constrained(1, 1, 32)

        // SignalStatusPackage: extension absent; requester, outbound, second present.
        out.bit(false)
        out.bit(true)
        out.bit(true)
        out.bit(false)
        out.bit(true)
        out.bit(false)
        out.bit(false)
        writeRequester(out)
        writeAccessPointLane(out, 31)
        writeAccessPointLane(out, 16)
        out.constrained(12_346, 0, 65_535)
        writeExtensibleEnum(out, SsemResponseStatus.Granted.code, 8)
        return out.toByteArray()
    }

    private fun writeSignalRequesterInfo(out: UperBitWriter) {
        out.bit(false)
        out.bit(false)
        out.bit(false)
        out.constrained(1, 0, 1)
        out.constrained(0x0102_0304L, 0, 0xffff_ffffL)
        out.constrained(5, 0, 255)
        out.constrained(27, 0, 127)
    }

    private fun writeSignalRequesterInfoWithTypeData(out: UperBitWriter) {
        // SignalRequesterInfo: extension absent; role and typeData present.
        out.bit(false)
        out.bit(true)
        out.bit(true)
        out.constrained(1, 0, 1)
        out.constrained(0x0102_0304L, 0, 0xffff_ffffL)
        out.constrained(5, 0, 255)
        out.constrained(27, 0, 127)
        writeTramRole(out)

        // RequestorType: extension absent; subrole, request, iso3883, hpmsType and regional present.
        out.bit(false)
        repeat(5) { out.bit(true) }
        writeTramRole(out)
        out.constrained(3, 0, 15)
        out.constrained(14, 0, 15)
        out.constrained(200, 0, 255)
        writeExtensibleEnum(out, 6, 16)
        // A single RegionalExtension: an unassigned region ID and a two-octet open type.
        out.constrained(255, 0, 255)
        out.bit(false)
        out.bits(2, 7)
        out.bits(0xabcd, 16)
    }

    /** `tram (23)`: the first BasicVehicleRole extension value, as a normally small number. */
    private fun writeTramRole(out: UperBitWriter) {
        out.bit(true)
        out.bit(false)
        out.bits(0, 6)
    }

    private fun writeIntersectionReferenceId(out: UperBitWriter, region: Int, id: Int) {
        out.bit(true)
        out.constrained(region.toLong(), 0, 65_535)
        out.constrained(id.toLong(), 0, 65_535)
    }

    private fun writeAccessPointLane(out: UperBitWriter, laneId: Int) {
        out.bit(false)
        out.constrained(0, 0, 2)
        out.constrained(laneId.toLong(), 0, 255)
    }

    private fun writeExtensibleEnum(out: UperBitWriter, value: Int, rootValues: Int) {
        out.bit(false)
        out.constrained(value.toLong(), 0, (rootValues - 1).toLong())
    }

    private companion object {
        /** ITS PDU header: protocol version 2, message ID 10 (SSEM), station ID 42. */
        val ITS_PDU_HEADER = byteArrayOf(2, 10, 0, 0, 0, 42)
    }
}
