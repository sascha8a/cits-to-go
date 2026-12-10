package org.opentrafficmap.citstogo.gnss

import kotlin.math.hypot

/**
 * Decides whether a measurement is consistent with what the filter expected (its normalised innovation squared, NIS),
 * and whether a run of rejected fixes agrees with itself often enough to be believed: a car that was moved on a
 * ferry, or a long tunnel exit, produces fixes that are all "wrong" relative to the prediction. Any filter can use it.
 */
class OutlierGate {
    var enabled = true

    /** Multiplies the thresholds; above 1 accepts more. */
    var scale = 1.0

    private var last: Rejected? = null
    private var run = 0

    private class Rejected(val eastM: Double, val northM: Double, val elapsedNanos: Long)

    /** [nis] of a 2-dimensional measurement (a position). */
    fun passesPosition(nis: Double) = !enabled || nis <= CHI2_2D_999 * scale

    /** [nis] of a scalar measurement (speed, course). */
    fun passesScalar(nis: Double) = !enabled || nis <= CHI2_1D_999 * scale

    /**
     * Records a rejected fix at [eastM], [northM] and returns true once [REQUIRED] consecutive ones lie close
     * together, allowing for the distance a device moving at [speedMps] covers between them.
     */
    fun persists(eastM: Double, northM: Double, elapsedNanos: Long, sigmaM: Double, speedMps: Float?): Boolean {
        val before = last
        val agrees = before != null && hypot(eastM - before.eastM, northM - before.northM) <=
            3 * sigmaM + (speedMps ?: 0f) * (elapsedNanos - before.elapsedNanos) / NANOS_PER_SECOND + 10.0
        run = if (agrees) run + 1 else 1
        last = Rejected(eastM, northM, elapsedNanos)
        return run >= REQUIRED
    }

    fun clear() {
        last = null
        run = 0
    }

    companion object {
        /** Chi-square, 99.9 %. */
        const val CHI2_2D_999 = 13.82
        const val CHI2_1D_999 = 10.83
        private const val REQUIRED = 3
        private const val NANOS_PER_SECOND = 1_000_000_000.0
    }
}
