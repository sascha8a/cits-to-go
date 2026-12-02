package org.opentrafficmap.citstogo.cam

import kotlin.math.min

/**
 * CAM generation interval in ms. EN 302 637-2 allows 100..1000 ms; the debug menu unlocks a 1 ms
 * stress-test floor.
 */
object CamInterval {
    const val STANDARD_MIN_MS = 100

    const val MAX_MS = 1_000

    const val DEFAULT_MS = 500

    const val STRESS_TEST_MIN_MS = 1

    const val TRIGGER_CHECK_MS = 100L

    fun minMs(stressTestEnabled: Boolean): Int =
        if (stressTestEnabled) STRESS_TEST_MIN_MS else STANDARD_MIN_MS

    fun rangeMs(stressTestEnabled: Boolean): IntRange = minMs(stressTestEnabled)..MAX_MS

    fun clamp(intervalMs: Int, stressTestEnabled: Boolean): Int = intervalMs.coerceIn(rangeMs(stressTestEnabled))

    /** Clamped value, or the default if [text] is not a number. */
    fun parse(text: String, stressTestEnabled: Boolean): Int =
        text.trim().toIntOrNull()?.let { clamp(it, stressTestEnabled) } ?: DEFAULT_MS

    fun outsideStandard(intervalMs: Int): Boolean = intervalMs < STANDARD_MIN_MS

    fun outsideStandard(text: String): Boolean = text.trim().toIntOrNull()?.let(::outsideStandard) ?: false

    /** Scheduler tick: [TRIGGER_CHECK_MS], or shorter for stress-test intervals. */
    fun triggerCheckMs(intervalMs: Int): Long =
        min(TRIGGER_CHECK_MS, intervalMs.coerceAtLeast(STRESS_TEST_MIN_MS).toLong())

    /** Minimum gap for motion-triggered CAMs: [STANDARD_MIN_MS], or the interval itself when below it. */
    fun motionTriggerFloorMs(intervalMs: Int): Long =
        min(STANDARD_MIN_MS.toLong(), intervalMs.coerceAtLeast(STRESS_TEST_MIN_MS).toLong())
}
