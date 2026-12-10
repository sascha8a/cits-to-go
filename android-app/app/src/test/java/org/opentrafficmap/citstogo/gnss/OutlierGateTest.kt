package org.opentrafficmap.citstogo.gnss

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlierGateTest {
    @Test
    fun scaleMovesTheThresholdAndDisablingAcceptsAnything() {
        val gate = OutlierGate()
        assertFalse(gate.passesPosition(20.0))
        gate.scale = 2.0
        assertTrue(gate.passesPosition(20.0))
        gate.scale = 1.0
        gate.enabled = false
        assertTrue(gate.passesPosition(1e6))
        assertTrue(gate.passesScalar(1e6))
    }

    @Test
    fun threeAgreeingRejectedFixesPersist() {
        val gate = OutlierGate()
        assertFalse(gate.persists(100.0, 0.0, 1_000_000_000L, 3.0, 10f))
        assertFalse(gate.persists(110.0, 0.0, 2_000_000_000L, 3.0, 10f))
        assertTrue(gate.persists(120.0, 0.0, 3_000_000_000L, 3.0, 10f))
    }

    @Test
    fun scatteredRejectedFixesDoNot() {
        val gate = OutlierGate()
        repeat(5) { assertFalse(gate.persists(it * 1000.0, 0.0, it * 1_000_000_000L, 3.0, 0f)) }
    }
}
