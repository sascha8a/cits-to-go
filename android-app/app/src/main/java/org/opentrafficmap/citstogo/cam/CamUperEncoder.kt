package org.opentrafficmap.citstogo.cam

import java.security.SecureRandom
import org.opentrafficmap.citstogo.gnss.GnssEstimate
import kotlin.math.ceil
import kotlin.math.roundToInt
import org.opentrafficmap.citstogo.protocol.ItsTime
import org.opentrafficmap.citstogo.protocol.StationType
import org.opentrafficmap.citstogo.protocol.uper.UperBitWriter

data class CamIdentity(
    val stationId: Long,
    val macAddress: ByteArray,
) {
    init {
        require(stationId in 0..0xffff_ffffL)
        require(macAddress.size == 6)
    }
}

/**
 * Fresh locally administered MAC address and random station ID, following the privacy practice
 * of periodically rotating the identifiers a station exposes. The MAC keeps the unicast bit
 * clear and the locally-administered bit set, matching the phone's stored identity format.
 */
fun randomizedCamIdentity(random: SecureRandom = SecureRandom()): CamIdentity {
    val stationId = random.nextInt().toLong() and 0xffff_ffffL
    val mac = ByteArray(6).also(random::nextBytes)
    mac[0] = ((mac[0].toInt() and 0xfc) or 0x02).toByte()
    return CamIdentity(stationId, mac)
}

data class CamPosition(
    val latitude: Int,
    val longitude: Int,
    val semiMajorConfidenceCm: Int,
    val semiMinorConfidenceCm: Int,
    val semiMajorOrientation: Int,
    val altitudeCm: Int,
    val altitudeConfidence: Int,
    val heading: Int,
    val headingConfidence: Int,
    val speedCms: Int,
    val speedConfidence: Int,
    val positionAccurate: Boolean,
) {
    companion object {
        fun unavailable(): CamPosition = CamPosition(
            latitude = 900_000_001,
            longitude = 1_800_000_001,
            semiMajorConfidenceCm = 4_095,
            semiMinorConfidenceCm = 4_095,
            semiMajorOrientation = 3_601,
            altitudeCm = 800_001,
            altitudeConfidence = 15,
            heading = 3_601,
            headingConfidence = 127,
            speedCms = 16_383,
            speedConfidence = 127,
            positionAccurate = false,
        )

        /** The ETSI confidence fields are 95 % values; the estimate carries them as such. */
        fun from(estimate: GnssEstimate): CamPosition {
            val horizontalCm = confidence(estimate.horizontal95M * 100.0, 4_093)
            return CamPosition(
                latitude = estimate.latitudeE7,
                longitude = estimate.longitudeE7,
                semiMajorConfidenceCm = horizontalCm,
                semiMinorConfidenceCm = horizontalCm,
                semiMajorOrientation = 0,
                altitudeCm = estimate.altitudeM?.let { (it * 100.0).roundToInt().coerceIn(-100_000, 800_000) } ?: 800_001,
                altitudeConfidence = estimate.vertical95M?.let { altitudeConfidence(it.toFloat()) } ?: 15,
                heading = estimate.headingDeg?.let { (it.mod(360.0) * 10.0).roundToInt().coerceIn(0, 3_600) } ?: 3_601,
                headingConfidence = estimate.heading95Deg?.takeIf { estimate.headingDeg != null }
                    ?.let { confidence(it * 10.0, 125) } ?: 127,
                speedCms = estimate.speedMps?.let { (it * 100.0).roundToInt().coerceIn(0, 16_382) } ?: 16_383,
                speedConfidence = estimate.speed95Mps?.takeIf { estimate.speedMps != null }
                    ?.let { confidence(it * 100.0, 125) } ?: 127,
                positionAccurate = estimate.positionAccurate,
            )
        }

        /** Rounded up to at least 1; one more than [largest] means "out of range". */
        private fun confidence(value: Double, largest: Int): Int =
            ceil(value).roundToInt().coerceAtLeast(1).let { if (it <= largest) it else largest + 1 }

        private fun altitudeConfidence(meters: Float): Int = when {
            meters <= 0.01f -> 0
            meters <= 0.02f -> 1
            meters <= 0.05f -> 2
            meters <= 0.1f -> 3
            meters <= 0.2f -> 4
            meters <= 0.5f -> 5
            meters <= 1f -> 6
            meters <= 2f -> 7
            meters <= 5f -> 8
            meters <= 10f -> 9
            meters <= 20f -> 10
            meters <= 50f -> 11
            meters <= 100f -> 12
            meters <= 200f -> 13
            else -> 14
        }
    }
}

object CamUperEncoder {
    fun timestampIts(nowUnixMs: Long): Long = ItsTime.fromUnixMs(nowUnixMs)

    fun encode(
        identity: CamIdentity,
        stationType: StationType,
        position: CamPosition,
        nowUnixMs: Long,
        dimensions: VehicleDimensions = VehicleDimensions.UNAVAILABLE,
    ): ByteArray {
        val out = UperBitWriter()

        // ItsPduHeader (CAM Release 1 uses protocolVersion 2 and messageID 2).
        out.constrained(2, 0, 255)
        out.constrained(2, 0, 255)
        out.constrained(identity.stationId, 0, 0xffff_ffffL)

        val generationDeltaTime = timestampIts(nowUnixMs).mod(65_536L)
        out.constrained(generationDeltaTime, 0, 65_535)

        // CamParameters extension marker, lowFrequency absent, specialVehicle absent.
        out.bit(false)
        out.bit(false)
        out.bit(false)

        // BasicContainer extension marker and station type.
        out.bit(false)
        out.constrained(stationType.code.toLong(), 0, 255)
        writeReferencePosition(out, position)

        // HighFrequencyContainer: root CHOICE, vehicle=0, RSU=1.
        out.bit(false)
        val rsu = stationType == StationType.ROAD_SIDE_UNIT
        out.bit(rsu)
        if (rsu) writeRsuHighFrequency(out) else writeVehicleHighFrequency(out, position, dimensions)

        return out.toByteArray()
    }

    private fun writeReferencePosition(out: UperBitWriter, p: CamPosition) {
        out.constrained(p.latitude.toLong(), -900_000_000, 900_000_001)
        out.constrained(p.longitude.toLong(), -1_800_000_000, 1_800_000_001)
        out.constrained(p.semiMajorConfidenceCm.toLong(), 0, 4_095)
        out.constrained(p.semiMinorConfidenceCm.toLong(), 0, 4_095)
        out.constrained(p.semiMajorOrientation.toLong(), 0, 3_601)
        out.constrained(p.altitudeCm.toLong(), -100_000, 800_001)
        out.constrained(p.altitudeConfidence.toLong(), 0, 15)
    }

    private fun writeVehicleHighFrequency(out: UperBitWriter, p: CamPosition, dimensions: VehicleDimensions) {
        repeat(7) { out.bit(false) } // All optional sensor/vehicle fields unavailable.
        out.constrained(p.heading.toLong(), 0, 3_601)
        out.constrained(p.headingConfidence.toLong(), 1, 127)
        out.constrained(p.speedCms.toLong(), 0, 16_383)
        out.constrained(p.speedConfidence.toLong(), 1, 127)
        out.constrained((if (p.speedCms == 16_383) 2 else 0).toLong(), 0, 2) // DriveDirection.
        out.constrained(dimensions.lengthValue.toLong(), 1, 1_023) // VehicleLengthValue, 1023 unavailable.
        out.constrained(dimensions.lengthConfidenceIndication.toLong(), 0, 4) // VehicleLengthConfidenceIndication.
        out.constrained(dimensions.widthValue.toLong(), 1, 62) // VehicleWidth, 62 unavailable.
        out.constrained(161, -160, 161) // LongitudinalAcceleration unavailable.
        out.constrained(102, 0, 102)
        out.constrained(1_023, -1_023, 1_023) // Curvature unavailable.
        out.constrained(7, 0, 7)
        out.bit(false) // CurvatureCalculationMode root value.
        out.constrained(2, 0, 2) // unavailable.
        out.constrained(32_767, -32_766, 32_767) // YawRate unavailable.
        out.constrained(8, 0, 8)
    }

    private fun writeRsuHighFrequency(out: UperBitWriter) {
        out.bit(false) // Extension marker.
        out.bit(false) // protectedCommunicationZonesRSU absent.
    }
}
