package org.opentrafficmap.citstogo.gnss

/**
 * Conversions between confidence levels. Android reports accuracies at 68 %, the ETSI confidence fields are defined
 * at 95 %. The horizontal error is two-dimensional (circular normal), the others one-dimensional.
 */
object Confidence {
    private const val RADIUS_68_PER_SIGMA = 1.515
    private const val RADIUS_95_PER_SIGMA = 2.448
    private const val VALUE_95_PER_SIGMA = 1.96

    /** Per-axis standard deviation from Android's horizontal accuracy radius. */
    fun sigmaFromRadius68(radius: Double): Double = radius / RADIUS_68_PER_SIGMA

    fun radius68(sigma: Double): Double = sigma * RADIUS_68_PER_SIGMA

    fun radius95(sigma: Double): Double = sigma * RADIUS_95_PER_SIGMA

    /** For heading, speed and altitude, whose 68 % value is one standard deviation. */
    fun value95(sigma: Double): Double = sigma * VALUE_95_PER_SIGMA
}
