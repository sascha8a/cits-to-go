package org.opentrafficmap.citstogo.intersection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.intersection.DriverFixtures.connection
import org.opentrafficmap.citstogo.intersection.DriverFixtures.green
import org.opentrafficmap.citstogo.intersection.DriverFixtures.map
import org.opentrafficmap.citstogo.intersection.DriverFixtures.red
import org.opentrafficmap.citstogo.intersection.DriverFixtures.spat

class DriverSignalsTest {
    private val arm = setOf(1, 6)

    private fun signals(spat: SpatIntersection?, nowMs: Long = 1_000L) = driverSignals(map, spat, arm, nowMs)

    @Test
    fun aSeparateLeftTurnLaneGetsItsOwnTileLeftOfTheOthers() {
        val (left, ahead) = signals(spat(1 to listOf(green(300)), 2 to listOf(red(200))))

        assertEquals(listOf(TurnDirection.Left), left.turns)
        assertEquals(SignalColor.Red, left.color)
        assertTrue(left.countsToGreen)
        assertEquals(10L, left.lowSeconds)
        assertEquals(listOf(TurnDirection.Straight, TurnDirection.Right), ahead.turns)
        assertEquals(SignalColor.Green, ahead.color)
    }

    @Test
    fun signalGroupsThatShowTheSameAreOneTile() {
        val all = signals(spat(1 to listOf(red(200)), 2 to listOf(red(200)))).single()

        assertEquals(listOf(TurnDirection.Left, TurnDirection.Straight, TurnDirection.Right), all.turns)
    }

    @Test
    fun sentManeuversWinOverTheLaneGeometry() {
        val slanted = map.copy(
            lanes = map.lanes.map {
                if (it.id == 6) it.copy(connections = listOf(connection(3, group = 2, maneuvers = Maneuver.LEFT))) else it
            },
        )

        val left = driverSignals(slanted, spat(1 to listOf(green(300)), 2 to listOf(red(200))), arm, 1_000L).first()

        assertEquals(listOf(TurnDirection.Left), left.turns)
    }

    @Test
    fun redCountsDownToTheEndOfTheLastNonGreenEvent() {
        val spat = spat(
            2 to listOf(
                SignalEvent(MovementPhaseState.StopAndRemain, 200, null, 300, null),
                SignalEvent(MovementPhaseState.PreMovement, 230, null, 330, null),
                SignalEvent(MovementPhaseState.ProtectedAllowed, 400, null, 500, null),
            ),
        )

        val signal = signals(spat).first()

        // Green begins when the red-amber event ends: 23..33 s from the 10 s message time.
        assertEquals(13L, signal.lowSeconds)
        assertEquals(23L, signal.highSeconds)
        assertEquals(TimingQuality.Range, signal.quality)
    }

    @Test
    fun minimumOnlyTimingIsReportedAsSuch() {
        val signal = signals(spat(2 to listOf(SignalEvent(MovementPhaseState.StopAndRemain, 200, null, null, null)))).first()

        assertEquals(TimingQuality.MinimumOnly, signal.quality)
        assertEquals(10L, signal.lowSeconds)
        assertNull(signal.highSeconds)
    }

    @Test
    fun oldOrMissingSpatIsMarkedStale() {
        assertTrue(signals(spat(1 to listOf(red(200))), nowMs = 4_000L).all { it.stale })
        assertTrue(signals(null).all { it.stale })
    }

    @Test
    fun theCardColourFollowsTheSignalAndOnlyGreenIsGreen() {
        val colors = SignalColor.entries.associateWith { it.cardColorResId() }

        assertEquals(
            mapOf(
                SignalColor.Red to R.color.driver_card_red,
                SignalColor.RedAmber to R.color.driver_card_red,
                SignalColor.Green to R.color.driver_card_green,
                SignalColor.Amber to R.color.driver_card_amber,
                SignalColor.Flashing to R.color.driver_card_amber,
                SignalColor.Dark to R.color.driver_card_inactive,
                SignalColor.Unknown to R.color.driver_card_inactive,
            ),
            colors,
        )
    }
}
