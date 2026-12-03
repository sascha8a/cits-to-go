package org.opentrafficmap.citstogo.ui.approval

/**
 * Decides whether an accelerometer reading counts as the deliberate shake that unlocks the TX approval slider.
 * A reading counts when it is at least [minG] and at least [cooldownMs] after the last one that counted.
 */
internal class ShakeGate(
    private val minG: Float = 2.7f,
    private val cooldownMs: Long = 1_200L,
) {
    private var lastAcceptedMs: Long? = null

    /** Returns true and starts the cooldown if this reading counts as a shake. */
    fun accept(gForce: Float, elapsedMs: Long): Boolean {
        val previous = lastAcceptedMs
        if (!gForce.isFinite() || gForce < minG || (previous != null && elapsedMs - previous < cooldownMs)) return false
        lastAcceptedMs = elapsedMs
        return true
    }
}
