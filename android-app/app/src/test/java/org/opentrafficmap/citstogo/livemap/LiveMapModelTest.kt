package org.opentrafficmap.citstogo.livemap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveMapModelTest {
    private val nowMs = 1_785_242_510_000L
    private val car = LiveMapStation(
        stationId = 0x8000_0001L,
        stationType = 5,
        roadSideUnit = false,
        latitude = 482_024_036,
        longitude = -163_691_773,
        heading = 1_355,
        lastHeading = 1_355,
        speedCms = 1_389,
        trailer = false,
        receivedAtMs = nowMs - 1_000,
    )
    private val jam = LiveMapDenm(
        originatingStationId = 0x8000_0001L,
        sequenceNumber = 4_711,
        stationType = 5,
        latitude = 482_024_036,
        longitude = 163_691_773,
        causeCode = 1,
        subCauseCode = 0,
        informationQuality = 1,
        detectedAtMs = nowMs - 5_000,
        receivedAtMs = nowMs - 1_000,
        expiresAtMs = nowMs + 55_000,
    )

    @Test
    fun stationIsShownForThreeStaleTimes() {
        for (staleMs in listOf(5_000L, 10_000L, 300_000L)) {
            assertEquals("$staleMs", 1, stationsAtAge(3 * staleMs, staleMs).size)
            assertEquals("$staleMs", 0, stationsAtAge(3 * staleMs + 1, staleMs).size)
        }
    }

    @Test
    fun staleTimeIsLimitedToTheSettingRange() {
        assertEquals(1, stationsAtAge(15_000, staleAfterMs = 1_000).size)
        assertEquals(0, stationsAtAge(15_001, staleAfterMs = 1_000).size)
        assertEquals(1, stationsAtAge(900_000, staleAfterMs = 3_600_000).size)
        assertEquals(0, stationsAtAge(900_001, staleAfterMs = 3_600_000).size)
    }

    @Test
    fun stationTurnsStaleAfterTheStaleTimeWhileReceiving() {
        assertFalse(stationsAtAge(10_000, 10_000).single().stale)
        assertTrue(stationsAtAge(10_001, 10_000).single().stale)
        assertFalse(stationsAtAge(30_000, 10_000, receiving = false).single().stale)
    }

    @Test
    fun roadSideUnitsFollowTheSameStaleTime() {
        val roadSideUnit = car.copy(roadSideUnit = true, heading = null, lastHeading = null, speedCms = null)

        assertTrue(stationsAtAge(10_001, 10_000, roadSideUnit).single().stale)
        assertEquals(0, stationsAtAge(30_001, 10_000, roadSideUnit).size)
    }

    @Test
    fun denmTurnsStaleWhenNotRepeatedWithinTheStaleTimeWhileReceiving() {
        val heard = jam.copy(receivedAtMs = nowMs - 10_000)
        val silent = jam.copy(receivedAtMs = nowMs - 10_001)

        assertFalse(denmsAt(nowMs, heard).single().stale)
        assertTrue(denmsAt(nowMs, silent).single().stale)
        assertFalse(denmsAt(nowMs, silent, receiving = false).single().stale)
    }

    @Test
    fun ageIsNeverNegative() {
        val station = stationsAtAge(-5_000).single()

        assertEquals(0, station.ageMs)
        assertFalse(station.stale)
    }

    @Test
    fun stationIsInDisplayUnits() {
        val station = stationsAtAge(1_000).single()

        assertEquals(
            StationMarker(
                stationId = 0x8000_0001L,
                stationType = 5,
                typeLabel = "Passenger car",
                latitude = 48.2024036,
                longitude = -16.3691773,
                headingDeg = 135.5,
                directionDeg = 135.5,
                speedMps = 13.89,
                trailer = false,
                icon = "station-car",
                ageMs = 1_000,
                stale = false,
            ),
            station,
        )
    }

    @Test
    fun trailerIsCarriedOver() {
        assertTrue(stationsAtAge(1_000, station = car.copy(trailer = true)).single().trailer)
        assertFalse(stationsAtAge(1_000).single().trailer)
    }

    @Test
    fun stationWithoutHeadingIsADot() {
        val dot = car.copy(stationType = 42, heading = null, lastHeading = null, speedCms = null)

        val station = stationsAtAge(1_000, station = dot).single()

        assertEquals(null, station.headingDeg)
        assertEquals(null, station.directionDeg)
        assertEquals(null, station.speedMps)
        assertEquals("station-unknown", station.icon)
        assertEquals("Unknown (42)", station.typeLabel)
    }

    @Test
    fun standingStationKeepsItsDirection() {
        val standing = car.copy(heading = null, speedCms = 0, trailer = true)

        val station = stationsAtAge(1_000, station = standing).single()

        assertEquals(null, station.headingDeg)
        assertEquals(135.5, station.directionDeg!!, 0.0)
        assertTrue(station.trailer)
    }

    @Test
    fun denmIsShownUntilItExpires() {
        assertEquals(1, denmsAt(jam.expiresAtMs - 1).size)
        assertEquals(0, denmsAt(jam.expiresAtMs).size)
    }

    @Test
    fun denmIsReadyForDisplay() {
        assertEquals(
            DenmMarker(
                id = "2147483649/4711",
                originatingStationId = 0x8000_0001L,
                stationType = 5,
                stationTypeLabel = "Passenger car",
                latitude = 48.2024036,
                longitude = 16.3691773,
                label = "Traffic jam",
                causeLabel = "Traffic jam",
                iconGroup = DenmIconGroup.TrafficJam,
                eventZone = emptyList(),
                traces = emptyList(),
                causeCode = 1,
                subCauseCode = 0,
                informationQuality = 1,
                infrastructure = false,
                sinceDetectionMs = 5_000,
                sinceReceivedMs = 1_000,
                expiresAtMs = nowMs + 55_000,
            ),
            denmsAt(nowMs).single(),
        )
    }

    @Test
    fun infrastructureUpdatesTheDetectionTime() {
        for (stationType in 0..255) {
            val denm = denmsAt(nowMs, jam.copy(stationType = stationType)).single()
            assertEquals("$stationType", stationType in setOf(9, 10, 15), denm.infrastructure)
        }
    }

    @Test
    fun unknownAndMissingCausesHaveFallbacks() {
        val unknown = denmsAt(nowMs, jam.copy(causeCode = 42, subCauseCode = 7)).single()
        val missing = denmsAt(nowMs, jam.copy(causeCode = null, subCauseCode = null)).single()

        assertEquals("Cause 42 / sub 7", unknown.label)
        assertEquals("Cause 42", unknown.causeLabel)
        assertEquals(DenmIconGroup.Hazard, unknown.iconGroup)
        assertEquals("Unknown cause", missing.label)
        assertEquals("Unknown cause", missing.causeLabel)
        assertEquals(DenmIconGroup.Hazard, missing.iconGroup)
    }

    @Test
    fun mapLabelIsTheCauseAlone() {
        val denm = denmsAt(nowMs, jam.copy(causeCode = 3, subCauseCode = 4)).single()

        assertEquals("Short-term stationary roadworks", denm.label)
        assertEquals("Roadworks", denm.causeLabel)
        assertEquals(DenmIconGroup.Roadworks, denm.iconGroup)
    }

    @Test
    fun eventZoneAndTracesAreInDegrees() {
        val denm = denmsAt(
            nowMs,
            jam.copy(
                eventZone = PositionLine(intArrayOf(482_024_036, 163_691_773, 482_014_036, 163_701_773)),
                traces = listOf(
                    PositionLine(intArrayOf(482_024_036, 163_691_773, 482_034_036, 163_681_773)),
                    PositionLine(intArrayOf(482_024_036, 163_691_773, 482_024_036, 163_671_773)),
                ),
            ),
        ).single()

        assertEquals(listOf(GeoPosition(48.2024036, 16.3691773), GeoPosition(48.2014036, 16.3701773)), denm.eventZone)
        assertEquals(
            listOf(
                listOf(GeoPosition(48.2024036, 16.3691773), GeoPosition(48.2034036, 16.3681773)),
                listOf(GeoPosition(48.2024036, 16.3691773), GeoPosition(48.2024036, 16.3671773)),
            ),
            denm.traces,
        )
    }

    @Test
    fun denmAgesAreNeverNegative() {
        val denm = denmsAt(nowMs, jam.copy(detectedAtMs = nowMs + 2_000, receivedAtMs = nowMs + 1_000)).single()

        assertEquals(0, denm.sinceDetectionMs)
        assertEquals(0, denm.sinceReceivedMs)
    }

    private fun stationsAtAge(
        ageMs: Long,
        staleAfterMs: Long = LiveMapModel.DEFAULT_STATION_TIMEOUT_MS,
        station: LiveMapStation = car,
        receiving: Boolean = true,
    ): List<StationMarker> =
        LiveMapModel.build(
            LiveMapSnapshot(listOf(station), emptyList()), station.receivedAtMs + ageMs, staleAfterMs, receiving,
        ).stations

    private fun denmsAt(nowMs: Long, denm: LiveMapDenm = jam, receiving: Boolean = true): List<DenmMarker> =
        LiveMapModel.build(
            LiveMapSnapshot(emptyList(), listOf(denm)), nowMs, LiveMapModel.DEFAULT_STATION_TIMEOUT_MS, receiving,
        ).denms
}
