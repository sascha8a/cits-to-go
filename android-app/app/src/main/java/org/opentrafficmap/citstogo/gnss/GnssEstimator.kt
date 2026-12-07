package org.opentrafficmap.citstogo.gnss

import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Turns provider fixes into [GnssEstimate]s. A constant-velocity Kalman filter in metres east and north of an origin;
 * both axes see the same noise, so they share one covariance. With [smoothing] off the fixes pass through, with only
 * the choice between providers applied. Not thread-safe.
 */
class GnssEstimator {
    var smoothing: Boolean = true
        set(value) {
            if (field != value) reset()
            field = value
        }

    /** Expected acceleration as a noise density in m²/s³; higher follows manoeuvres faster and smooths less. */
    var processNoise: Double = DEFAULT_PROCESS_NOISE

    var estimate: GnssEstimate? = null
        private set

    private var last: GnssSample? = null
    private var originLatitude = 0.0
    private var originLongitude = 0.0
    private var east = Axis()
    private var north = Axis()
    private var positionVariance = 0.0
    private var covariance = 0.0
    private var velocityVariance = 0.0
    private var optimism = 1.0
    private var outlier: GnssSample? = null
    private var outliers = 0
    private var heading: Double? = null
    private var headingSigma: Double? = null
    private var headingElapsedNanos = 0L
    private var lastPreciseElapsedNanos: Long? = null

    private data class Axis(var position: Double = 0.0, var velocity: Double = 0.0)

    fun reset() {
        estimate = null
        last = null
        optimism = 1.0
        outlier = null
        outliers = 0
        heading = null
        headingSigma = null
        lastPreciseElapsedNanos = null
    }

    /** Returns the new estimate, or null when [sample] was not used. */
    fun add(sample: GnssSample, satellites: SatelliteSummary? = null): GnssEstimate? {
        val previous = last
        if (previous != null) {
            if (previous.mock != sample.mock) {
                reset()
            } else if (sample.elapsedNanos <= previous.elapsedNanos) {
                return null
            }
        }
        val precise = lastPreciseElapsedNanos
        if (!sample.provider.precise && precise != null && sample.elapsedNanos - precise < NETWORK_AFTER_NANOS) {
            return null
        }
        val next = if (smoothing) filtered(sample, satellites) ?: return null else raw(sample)
        last = sample
        if (sample.provider.precise) lastPreciseElapsedNanos = sample.elapsedNanos
        estimate = next
        return next
    }

    private fun raw(sample: GnssSample): GnssEstimate {
        val speed = sample.speedMps?.toDouble()
        val bearing = sample.bearingDeg?.toDouble()
        if (bearing != null && (speed == null || speed >= MIN_RAW_BEARING_SPEED_MPS)) {
            holdHeading(bearing, sample.bearingAccuracyDeg?.toDouble(), sample.elapsedNanos)
        }
        return output(
            sample,
            latitude = sample.latitude,
            longitude = sample.longitude,
            horizontalSigma = reportedSigma(sample),
            speed = speed,
            speedSigma = sample.speedAccuracyMps?.toDouble(),
        )
    }

    private fun filtered(sample: GnssSample, satellites: SatelliteSummary?): GnssEstimate? {
        var sigma = reportedSigma(sample)
        if (sample.provider.precise && satellites?.weak == true) sigma *= WEAK_SIGNAL_FACTOR
        val previous = last
        val restart = previous == null ||
            sample.elapsedNanos - previous.elapsedNanos > RESTART_AFTER_NANOS ||
            // Satellite positions replace a network guess outright.
            sample.provider.precise && !previous.provider.precise
        if (restart) {
            start(sample, sigma)
        } else {
            val seconds = (sample.elapsedNanos - previous!!.elapsedNanos) / NANOS_PER_SECOND
            val standing = sample.speedMps != null && sample.speedMps < STANDING_SPEED_MPS
            val before = snapshot()
            predict(seconds, if (standing) STANDING_PROCESS_NOISE else processNoise)
            val de = metresEast(sample.longitude) - east.position
            val dn = metresNorth(sample.latitude) - north.position
            val distanceSquared = de * de + dn * dn
            if (distanceSquared / (positionVariance + sigma * sigma * optimism) > OUTLIER_GATE) {
                if (!persists(sample, sigma)) {
                    // As if this fix had not arrived; consumers extrapolate the previous estimate.
                    restore(before)
                    return null
                }
                start(sample, sigma)
            } else {
                // How much farther the fixes land from the prediction than their accuracy claims.
                optimism = (OPTIMISM_MEMORY * optimism +
                    (1 - OPTIMISM_MEMORY) * distanceSquared / (positionVariance + sigma * sigma) / 2.0)
                    .coerceIn(1.0, MAX_OPTIMISM)
                // Standing GNSS drifts; trust it less then.
                val noise = sigma * sigma * optimism * if (standing) STANDING_DRIFT_FACTOR else 1.0
                correctPosition(de, dn, noise)
                correctVelocity(sample)
            }
        }
        outliers = 0
        outlier = null

        val speed = hypot(east.velocity, north.velocity)
        // Without a measured or well-observed velocity there is no speed to report.
        val speedKnown = sqrt(velocityVariance) <= MAX_REPORTED_SPEED_SIGMA
        // Never claim to be better than the receiver does: its errors are correlated in time, so averaging them
        // does not remove them.
        val horizontalSigma = maxOf(sqrt(positionVariance), sigma * sqrt(optimism))
        val speedSigma = maxOf(sqrt(velocityVariance), sample.speedAccuracyMps?.toDouble() ?: 0.0)
        if (speedKnown && speed >= MIN_HEADING_SPEED_MPS) {
            val course = (Math.toDegrees(atan2(east.velocity, north.velocity)) + 360.0) % 360.0
            val courseSigma = maxOf(Math.toDegrees(atan(speedSigma / speed)), sample.bearingAccuracyDeg?.toDouble() ?: 0.0)
            holdHeading(course, courseSigma, sample.elapsedNanos)
        }
        return output(
            sample,
            latitude = originLatitude + north.position / METRES_PER_DEGREE,
            longitude = originLongitude + east.position / metresPerDegreeEast(),
            horizontalSigma = horizontalSigma,
            speed = speed.takeIf { speedKnown },
            speedSigma = speedSigma.takeIf { speedKnown },
        )
    }

    private fun output(
        sample: GnssSample,
        latitude: Double,
        longitude: Double,
        horizontalSigma: Double,
        speed: Double?,
        speedSigma: Double?,
    ): GnssEstimate {
        val headingAge = (sample.elapsedNanos - headingElapsedNanos) / NANOS_PER_SECOND
        val held = heading?.takeIf { headingAge <= MAX_HEADING_HOLD_S }
        return GnssEstimate(
            latitude = latitude,
            longitude = longitude,
            horizontalSigmaM = horizontalSigma,
            altitudeM = sample.altitudeM,
            verticalSigmaM = sample.verticalAccuracyM?.takeIf { it > 0f }?.toDouble(),
            speedMps = speed,
            speedSigmaMps = speedSigma,
            headingDeg = held,
            // A held heading gets less certain the longer ago it was measured.
            headingSigmaDeg = headingSigma?.takeIf { held != null }?.plus(headingAge * HELD_HEADING_DEG_PER_S),
            utcMs = sample.utcMs,
            elapsedNanos = sample.elapsedNanos,
            fixElapsedNanos = sample.elapsedNanos,
            provider = sample.provider,
            mock = sample.mock,
            smoothed = smoothing,
            processNoise = processNoise,
        )
    }

    private fun holdHeading(degrees: Double, sigma: Double?, elapsedNanos: Long) {
        heading = degrees
        headingSigma = sigma
        headingElapsedNanos = elapsedNanos
    }

    private fun reportedSigma(sample: GnssSample): Double {
        val radius = sample.horizontalAccuracyM?.takeIf { it > 0f }?.toDouble()
            ?: if (sample.provider.precise) UNKNOWN_PRECISE_RADIUS_M else UNKNOWN_NETWORK_RADIUS_M
        return Confidence.sigmaFromRadius68(radius).coerceAtLeast(MIN_SIGMA_M)
    }

    private fun start(sample: GnssSample, sigma: Double) {
        originLatitude = sample.latitude
        originLongitude = sample.longitude
        east = Axis()
        north = Axis()
        positionVariance = sigma * sigma
        covariance = 0.0
        velocityVariance = UNKNOWN_VELOCITY_VARIANCE
        velocityOf(sample)?.let { (ve, vn, noise) ->
            east.velocity = ve
            north.velocity = vn
            velocityVariance = noise
        }
    }

    private data class Filter(val east: Axis, val north: Axis, val p: Double, val c: Double, val v: Double)

    private fun snapshot() = Filter(east.copy(), north.copy(), positionVariance, covariance, velocityVariance)

    private fun restore(filter: Filter) {
        east = filter.east
        north = filter.north
        positionVariance = filter.p
        covariance = filter.c
        velocityVariance = filter.v
    }

    private fun predict(seconds: Double, noise: Double) {
        east.position += east.velocity * seconds
        north.position += north.velocity * seconds
        positionVariance += seconds * (2 * covariance + seconds * velocityVariance) + noise * seconds * seconds * seconds / 3
        covariance += seconds * velocityVariance + noise * seconds * seconds / 2
        velocityVariance += noise * seconds
    }

    private fun correctPosition(de: Double, dn: Double, noise: Double) {
        val total = positionVariance + noise
        val positionGain = positionVariance / total
        val velocityGain = covariance / total
        east.position += positionGain * de
        north.position += positionGain * dn
        east.velocity += velocityGain * de
        north.velocity += velocityGain * dn
        velocityVariance -= velocityGain * covariance
        covariance *= 1 - positionGain
        positionVariance *= 1 - positionGain
    }

    private fun correctVelocity(sample: GnssSample) {
        val (ve, vn, noise) = velocityOf(sample) ?: return
        val total = velocityVariance + noise
        val positionGain = covariance / total
        val velocityGain = velocityVariance / total
        val de = ve - east.velocity
        val dn = vn - north.velocity
        east.position += positionGain * de
        north.position += positionGain * dn
        east.velocity += velocityGain * de
        north.velocity += velocityGain * dn
        positionVariance -= positionGain * covariance
        covariance *= 1 - velocityGain
        velocityVariance *= 1 - velocityGain
    }

    /** East and north speed measured by the receiver (Doppler), with its noise variance; zero while standing. */
    private fun velocityOf(sample: GnssSample): Triple<Double, Double, Double>? {
        val speed = sample.speedMps?.toDouble() ?: return null
        if (speed < STANDING_SPEED_MPS) return Triple(0.0, 0.0, STANDING_SPEED_SIGMA * STANDING_SPEED_SIGMA)
        val bearing = sample.bearingDeg?.let { Math.toRadians(it.toDouble()) } ?: return null
        val alongSigma = sample.speedAccuracyMps?.toDouble()?.takeIf { it > 0.0 } ?: UNKNOWN_SPEED_SIGMA
        val crossSigma = sample.bearingAccuracyDeg
            ?.let { speed * sin(Math.toRadians(it.toDouble().coerceAtMost(90.0))) } ?: alongSigma
        val sigma = maxOf(alongSigma, crossSigma, MIN_SPEED_SIGMA)
        return Triple(speed * sin(bearing), speed * cos(bearing), sigma * sigma)
    }

    /** Whether rejected fixes agree with each other often enough to be where the device really is now. */
    private fun persists(sample: GnssSample, sigma: Double): Boolean {
        val before = outlier
        val agrees = before != null && hypot(
            metresEast(sample.longitude) - metresEast(before.longitude),
            metresNorth(sample.latitude) - metresNorth(before.latitude),
        ) <= 3 * sigma + (sample.speedMps ?: 0f) * (sample.elapsedNanos - before.elapsedNanos) / NANOS_PER_SECOND + 10.0
        outliers = if (agrees) outliers + 1 else 1
        outlier = sample
        return outliers >= OUTLIERS_TO_ACCEPT
    }

    private fun metresPerDegreeEast() = METRES_PER_DEGREE * cos(Math.toRadians(originLatitude))

    private fun metresEast(longitude: Double) = (longitude - originLongitude) * metresPerDegreeEast()

    private fun metresNorth(latitude: Double) = (latitude - originLatitude) * METRES_PER_DEGREE

    companion object {
        const val DEFAULT_PROCESS_NOISE = 3.0
        private const val NANOS_PER_SECOND = 1_000_000_000.0
        private const val NETWORK_AFTER_NANOS = 5_000_000_000L
        private const val RESTART_AFTER_NANOS = 10_000_000_000L
        private const val UNKNOWN_PRECISE_RADIUS_M = 10.0
        private const val UNKNOWN_NETWORK_RADIUS_M = 50.0
        private const val MIN_SIGMA_M = 1.0
        private const val WEAK_SIGNAL_FACTOR = 1.5
        private const val MAX_OPTIMISM = 9.0
        private const val OPTIMISM_MEMORY = 0.9
        /** Chi-square with two degrees of freedom, 99.9 %. */
        private const val OUTLIER_GATE = 13.82
        private const val OUTLIERS_TO_ACCEPT = 3
        private const val STANDING_SPEED_MPS = 0.5
        private const val STANDING_SPEED_SIGMA = 0.3
        private const val STANDING_PROCESS_NOISE = 0.1
        private const val STANDING_DRIFT_FACTOR = 4.0
        private const val MIN_SPEED_SIGMA = 0.2
        private const val UNKNOWN_SPEED_SIGMA = 1.0
        private const val UNKNOWN_VELOCITY_VARIANCE = 25.0
        private const val MAX_REPORTED_SPEED_SIGMA = 3.0
        private const val MIN_HEADING_SPEED_MPS = 1.5
        private const val MIN_RAW_BEARING_SPEED_MPS = 0.5
        private const val MAX_HEADING_HOLD_S = 120.0
        private const val HELD_HEADING_DEG_PER_S = 0.5
    }
}
