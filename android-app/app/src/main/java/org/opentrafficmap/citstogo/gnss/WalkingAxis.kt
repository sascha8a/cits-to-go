package org.opentrafficmap.citstogo.gnss

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Finds the line a person walks along from the horizontal acceleration of their steps: its principal axis (PCA) points
 * forward and backward, wherever the phone is carried. The direction is therefore known only modulo 180 degrees.
 * Windows without steps, without a clear axis or with a turn in them give nothing. Not thread-safe.
 */
internal class WalkingAxis {
    /** [axisDeg] is clockwise from north in `0 until 180`; [sigmaDeg] is its standard deviation. */
    data class Axis(val axisDeg: Double, val sigmaDeg: Double)

    /** Whether the latest complete window contained steps. */
    var walking = false
        private set
    var stepRateHz = 0.0
        private set

    private val east = ArrayList<Double>()
    private val north = ArrayList<Double>()
    private val signal = ArrayList<Double>()
    private val times = ArrayList<Long>()
    private var vertical = true
    private var turn = 0.0

    fun reset() {
        clearWindow()
        walking = false
        stepRateHz = 0.0
    }

    /** Returns an axis when [sample] completes a window that shows one. */
    fun add(sample: ImuSample): Axis? {
        val e = sample.eastAccelMps2?.toDouble() ?: return null
        val n = sample.northAccelMps2?.toDouble() ?: return null
        val previous = times.lastOrNull()
        if (previous != null && (sample.elapsedNanos <= previous || sample.elapsedNanos - previous > MAX_GAP_NANOS)) clearWindow()
        // Old recordings have no vertical component; the horizontal magnitude shows the steps almost as well.
        val up = sample.upAccelMps2?.toDouble()
        if (times.isEmpty()) vertical = up != null
        val last = times.lastOrNull()
        if (last != null) turn += (sample.yawRateRadS ?: 0f) * (sample.elapsedNanos - last) / NANOS_PER_SECOND
        east += e
        north += n
        signal += if (vertical) up ?: 0.0 else sqrt(e * e + n * n)
        times += sample.elapsedNanos
        val span = sample.elapsedNanos - times.first()
        if (span < WINDOW_NANOS) return null
        val axis = evaluate(span / NANOS_PER_SECOND)
        clearWindow()
        return axis
    }

    private fun clearWindow() {
        east.clear()
        north.clear()
        signal.clear()
        times.clear()
        turn = 0.0
    }

    private fun evaluate(seconds: Double): Axis? {
        if (times.size < MIN_SAMPLES) {
            walking = false
            return null
        }
        val steps = countSteps()
        stepRateHz = steps / seconds
        val maximum = if (vertical) MAX_STEP_RATE_HZ else MAX_STEP_RATE_HZ * 1.7
        walking = stepRateHz in MIN_STEP_RATE_HZ..maximum
        if (!walking || abs(Math.toDegrees(turn)) > MAX_TURN_DEG) return null

        val meanEast = east.average()
        val meanNorth = north.average()
        var ee = 0.0
        var nn = 0.0
        var en = 0.0
        for (i in east.indices) {
            val de = east[i] - meanEast
            val dn = north[i] - meanNorth
            ee += de * de
            nn += dn * dn
            en += de * dn
        }
        val mean = (ee + nn) / 2
        val half = sqrt((nn - ee) * (nn - ee) / 4 + en * en)
        val ratio = (mean + half) / (mean - half).coerceAtLeast(1e-9)
        if (ratio < MIN_EIGENVALUE_RATIO) return null
        val axis = (Math.toDegrees(0.5 * atan2(2 * en, nn - ee)) + 180.0) % 180.0
        val sigma = (TYPICAL_SIGMA_DEG * sqrt(TYPICAL_RATIO / ratio)).coerceIn(MIN_SIGMA_DEG, MAX_SIGMA_DEG)
        return Axis(axis, sigma)
    }

    /** Peaks of the low-passed signal that stand out of it, at most one per [MIN_STEP_NANOS]. */
    private fun countSteps(): Int {
        val smooth = DoubleArray(signal.size)
        var value = signal[0]
        for (i in signal.indices) {
            val dt = if (i == 0) 0.0 else (times[i] - times[i - 1]) / NANOS_PER_SECOND
            value += (signal[i] - value) * (dt / (LOW_PASS_S + dt))
            smooth[i] = value
        }
        val mean = smooth.average()
        val deviation = sqrt(smooth.sumOf { (it - mean) * (it - mean) } / smooth.size)
        if (deviation < if (vertical) MIN_STEP_DEVIATION else MIN_HORIZONTAL_DEVIATION) return 0
        val threshold = mean + deviation * 0.5
        var steps = 0
        var above = false
        var lastStep = Long.MIN_VALUE / 2
        for (i in smooth.indices) {
            if (!above && smooth[i] > threshold) {
                above = true
                if (times[i] - lastStep >= MIN_STEP_NANOS) {
                    steps++
                    lastStep = times[i]
                }
            } else if (above && smooth[i] < mean) {
                above = false
            }
        }
        return steps
    }

    private companion object {
        const val NANOS_PER_SECOND = 1_000_000_000.0
        const val WINDOW_NANOS = 2_000_000_000L
        const val MAX_GAP_NANOS = 300_000_000L
        const val MIN_SAMPLES = 40
        const val MIN_STEP_NANOS = 300_000_000L
        const val MIN_STEP_RATE_HZ = 1.2
        const val MAX_STEP_RATE_HZ = 2.8
        const val LOW_PASS_S = 0.05
        const val MIN_STEP_DEVIATION = 0.6
        const val MIN_HORIZONTAL_DEVIATION = 0.3
        const val MAX_TURN_DEG = 15.0
        const val MIN_EIGENVALUE_RATIO = 2.0
        const val TYPICAL_RATIO = 3.0
        const val TYPICAL_SIGMA_DEG = 12.0
        const val MIN_SIGMA_DEG = 8.0
        const val MAX_SIGMA_DEG = 20.0
    }
}
