package org.opentrafficmap.citstogo.gnss

/**
 * Plays recorded measurements back in order with their recorded spacing divided by [speed]. [post] runs a task after
 * a delay on the consumer's thread, so playback needs no thread or clock of its own and runs deterministically in tests.
 */
internal class ReplayPlayer(
    measurements: List<PositionMeasurement>,
    private val post: (delayMs: Long, task: () -> Unit) -> Unit,
    private val speed: Double = 1.0,
    private val onFinished: () -> Unit = {},
) {
    private val ordered = measurements.sortedBy { it.elapsedNanos }
    private var generation = 0

    fun start(sink: (PositionMeasurement) -> Unit) {
        stop()
        val run = generation
        fun deliver(index: Int) {
            if (run != generation) return
            sink(ordered[index])
            if (run != generation) return
            val next = ordered.getOrNull(index + 1)
            if (next == null) {
                onFinished()
                return
            }
            val gapMs = ((next.elapsedNanos - ordered[index].elapsedNanos) / 1_000_000L / speed).toLong().coerceAtLeast(0)
            post(gapMs) { deliver(index + 1) }
        }
        if (ordered.isEmpty()) onFinished() else post(0) { deliver(0) }
    }

    fun stop() {
        generation++
    }
}
