package org.opentrafficmap.citstogo.gnss

import kotlin.math.acos
import kotlin.math.sqrt

/**
 * Notices the phone being re-oriented (taken out of a pocket, put back, re-seated in a mount) from the direction of
 * gravity in the phone's own frame. Turning with the phone leaves that direction alone, and the swing of a leg is
 * averaged out. Not thread-safe.
 */
internal class PoseTracker {
    /** [startedNanos] is when the old orientation was left. */
    data class Change(val startedNanos: Long)

    /** Smallest change in degrees that counts. */
    var thresholdDeg = CARRIED_THRESHOLD_DEG

    private val recent = ArrayDeque<Pair<Long, DoubleArray>>()
    private val smoothed = ArrayDeque<Pair<Long, DoubleArray>>()
    private var reference: DoubleArray? = null
    private var leftAt: Long? = null

    fun reset() {
        recent.clear()
        smoothed.clear()
        reference = null
        leftAt = null
    }

    fun add(elapsedNanos: Long, x: Double, y: Double, z: Double): Change? {
        val last = recent.lastOrNull()?.first
        if (last != null && (elapsedNanos < last || elapsedNanos - last > MAX_GAP_NANOS)) reset()
        recent.addLast(elapsedNanos to doubleArrayOf(x, y, z))
        while (elapsedNanos - recent.first().first > AVERAGE_NANOS) recent.removeFirst()
        if (elapsedNanos - recent.first().first < AVERAGE_NANOS / 2) return null
        val mean = normalised(DoubleArray(3) { i -> recent.sumOf { it.second[i] } }) ?: return null
        smoothed.addLast(elapsedNanos to mean)
        while (elapsedNanos - smoothed.first().first > SETTLE_NANOS) smoothed.removeFirst()

        val old = reference
        if (old == null) {
            reference = mean
            return null
        }
        val moved = angleDeg(old, mean)
        if (moved < thresholdDeg / 2) {
            leftAt = null
            // Follow slow drift, such as a phone sliding down in a pocket.
            reference = normalised(DoubleArray(3) { i -> old[i] + (mean[i] - old[i]) * REFERENCE_ADAPTION })
            return null
        }
        val started = leftAt ?: elapsedNanos.also { leftAt = it }
        if (moved < thresholdDeg || angleDeg(smoothed.first().second, mean) > SETTLED_DEG) return null
        reference = mean
        leftAt = null
        return Change(started - AVERAGE_NANOS)
    }

    private fun normalised(v: DoubleArray): DoubleArray? {
        val length = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        return if (length < 1e-6) null else DoubleArray(3) { v[it] / length }
    }

    private fun angleDeg(a: DoubleArray, b: DoubleArray) =
        Math.toDegrees(acos((a[0] * b[0] + a[1] * b[1] + a[2] * b[2]).coerceIn(-1.0, 1.0)))

    companion object {
        const val CARRIED_THRESHOLD_DEG = 35.0
        const val MOUNTED_THRESHOLD_DEG = 60.0
        private const val AVERAGE_NANOS = 1_600_000_000L
        private const val SETTLE_NANOS = 1_000_000_000L
        private const val SETTLED_DEG = 12.0
        private const val MAX_GAP_NANOS = 3_000_000_000L
        private const val REFERENCE_ADAPTION = 0.05
    }
}
