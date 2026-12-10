package org.opentrafficmap.citstogo.gnss

import kotlin.math.cos
import kotlin.math.sin

/** Synthetic walking: a strong push along the direction walked at the step rate and a weaker sway across it. */
object GaitFixtures {
    fun nanos(seconds: Double) = (seconds * 1e9).toLong() + 1_000_000_000L

    fun step(seconds: Double, directionDeg: Double, yawRate: Float = 0f): ImuSample {
        val direction = Math.toRadians(directionDeg)
        val forward = 2.0 * sin(2 * Math.PI * 1.8 * seconds)
        val sideways = 0.7 * sin(2 * Math.PI * 0.9 * seconds)
        return ImuSample(
            elapsedNanos = nanos(seconds),
            yawRateRadS = yawRate,
            eastAccelMps2 = (forward * sin(direction) + sideways * cos(direction)).toFloat(),
            northAccelMps2 = (forward * cos(direction) - sideways * sin(direction)).toFloat(),
            upAccelMps2 = (2.5 * cos(2 * Math.PI * 1.8 * seconds)).toFloat(),
        )
    }

    fun walk(from: Double, to: Double, directionDeg: Double): List<ImuSample> =
        (0 until ((to - from) * 50).toInt()).map { step(from + it * 0.02, directionDeg) }
}
