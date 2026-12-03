package org.opentrafficmap.citstogo.ui.approval

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShakeGateTest {
    @Test
    fun weakOrInvalidReadingsDoNotCount() {
        val gate = ShakeGate()
        assertFalse(gate.accept(2.69f, 0L))
        assertFalse(gate.accept(Float.NaN, 0L))
        assertFalse(gate.accept(Float.POSITIVE_INFINITY, 0L))
        assertTrue(gate.accept(2.7f, 0L))
    }

    @Test
    fun cooldownStartsOnlyFromAnAcceptedShake() {
        val gate = ShakeGate()
        assertFalse(gate.accept(1f, 0L))
        assertTrue(gate.accept(3f, 100L))
        assertFalse(gate.accept(3f, 1_299L))
        assertTrue(gate.accept(3f, 1_300L))
    }
}
