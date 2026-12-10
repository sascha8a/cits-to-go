package org.opentrafficmap.citstogo.gnss

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A loosely coupled extended Kalman filter for a device that moves along a heading, as a car, bicycle or pedestrian
 * does. State: east and north position (m, from an origin at the latest restart), speed (m/s), the direction the phone
 * points (rad, clockwise from north), gyroscope bias (rad/s) and the misalignment, the angle between that and the
 * direction of travel. The direction of travel is `yaw - misalignment`.
 *
 * - Prediction: the gyroscope's yaw rate (minus the bias) turns the yaw, the speed carries the position along the
 *   direction of travel, an optional world-frame acceleration changes the speed.
 * - The compass measures the yaw. The misalignment, which includes the magnetic declination, hardly changes for a
 *   mounted phone and drifts for a carried one.
 * - The direction of travel is measured by the receiver's course over ground, by the displacement between fixes
 *   ([DisplacementCourse]) and, for a carried phone, by the principal axis of the steps ([WalkingAxis]) and by how the
 *   phone is held while the user looks at it.
 * - A re-orientation of the phone ([PoseTracker]) keeps the direction of travel from before and derives the new
 *   misalignment from it, since taking a phone out does not change where its owner walks.
 * - Every update is tested against its expected innovation by the [OutlierGate].
 *
 * Not thread-safe.
 */
class EkfFilter : PositionFilter {
    override val kind get() = FilterKind.Ekf

    override var estimate: GnssEstimate? = null
        private set

    override val diagnostics: FilterDiagnostics
        get() = FilterDiagnostics(
            nis = nis,
            gyroBiasDegPerS = if (initialised) Math.toDegrees(x[B]) else null,
            deviceYawDeg = if (yawKnown) degrees360(x[PSI]) else null,
            misalignmentDeg = if (yawKnown && headingKnown) Math.toDegrees(wrap(x[M])) else null,
            misalignmentSigmaDeg = if (yawKnown && headingKnown) Math.toDegrees(sqrt(p[M * N + M])) else null,
            walking = walkingAxis.walking && !context.mounted && onFoot(),
            stepRateHz = walkingAxis.stepRateHz,
            poseChanges = poseChanges,
            imuActive = gyroFresh(time) && options.useGyro,
            positionCovariance = if (initialised) PositionCovariance(p[E * N + E], p[NORTH * N + NORTH], p[E * N + NORTH]) else null,
        )

    private var options = FilterOptions()
    private val gate = OutlierGate()

    private var initialised = false
    /** Whether the direction of travel, and the direction the phone points, have been measured. */
    private var headingKnown = false
    private var yawKnown = false
    private var originLatitude = 0.0
    private var originLongitude = 0.0
    private val x = DoubleArray(N)
    private var p = DoubleArray(N * N).also { it[B * N + B] = BIAS_INITIAL_VARIANCE }
    private var time = 0L
    private var lastFix: GnssSample? = null
    private var lastPreciseElapsedNanos: Long? = null
    private var optimism = 1.0
    private var nis: Double? = null
    private var reportedSigma = 1.0

    private var yawRate = 0.0
    private var yawRateAt = Long.MIN_VALUE
    private var accelEast = 0.0
    private var accelNorth = 0.0
    private var accelAt = Long.MIN_VALUE

    private var context = ContextSample(0L, mounted = false, viewing = false)
    private val walkingAxis = WalkingAxis()
    private val pose = PoseTracker()
    private val displacement = DisplacementCourse()
    private var poseChanges = 0
    private var upY = 0.0
    private var upZ = 0.0
    /** Gyroscope yaw smoothed over a couple of seconds, to notice turns between fixes. */
    private var turned = 0.0
    private var turnedSmooth = 0.0
    private var turnedAtAnchor = 0.0
    private var compassRejections = 0
    private var directionRejections = 0
    private var lastViewingPriorAt = Long.MIN_VALUE / 2

    private class Direction(val elapsedNanos: Long, val radians: Double, val variance: Double)

    private val history = ArrayDeque<Direction>()

    override fun configure(options: FilterOptions) {
        this.options = options
        gate.enabled = options.gateEnabled
        gate.scale = options.gateScale
    }

    override fun reset() {
        initialised = false
        headingKnown = false
        yawKnown = false
        estimate = null
        lastFix = null
        lastPreciseElapsedNanos = null
        optimism = 1.0
        nis = null
        time = 0L
        x.fill(0.0)
        p.fill(0.0)
        p[B * N + B] = BIAS_INITIAL_VARIANCE
        walkingAxis.reset()
        pose.reset()
        displacement.reset()
        history.clear()
        poseChanges = 0
        compassRejections = 0
        directionRejections = 0
        yawRateAt = Long.MIN_VALUE
        accelAt = Long.MIN_VALUE
        lastViewingPriorAt = Long.MIN_VALUE / 2
        gate.clear()
    }

    override fun onFix(sample: GnssSample, satellites: SatelliteSummary?): FixResult {
        val previous = lastFix
        if (previous != null) {
            if (previous.mock != sample.mock) {
                reset()
            } else if (sample.elapsedNanos <= previous.elapsedNanos) {
                return FixResult(null, null)
            }
        }
        val precise = lastPreciseElapsedNanos
        if (!sample.provider.precise && precise != null && sample.elapsedNanos - precise < NETWORK_AFTER_NANOS) {
            return FixResult(null, null)
        }
        var sigma = sigmaOf(sample)
        if (sample.provider.precise && satellites?.weak == true) sigma *= WEAK_SIGNAL_FACTOR
        val before = lastFix
        nis = null
        val restart = !initialised || before == null ||
            sample.elapsedNanos - before.elapsedNanos > RESTART_AFTER_NANOS ||
            sample.provider.precise && !before.provider.precise
        propagate(sample.elapsedNanos)
        if (restart) {
            start(sample, sigma)
            measureCourse(sample)
        } else {
            if (!fuse(sample, sigma)) return FixResult(null, nis)
        }
        measureDisplacement(sample, sigma)
        gate.clear()
        lastFix = sample
        reportedSigma = sigma
        if (sample.provider.precise) lastPreciseElapsedNanos = sample.elapsedNanos
        val result = output()
        estimate = result
        return FixResult(result, nis)
    }

    override fun onImu(sample: ImuSample) {
        propagate(sample.elapsedNanos)
        sample.yawRateRadS?.let {
            yawRate = it.toDouble()
            yawRateAt = sample.elapsedNanos
        }
        if (sample.eastAccelMps2 != null && sample.northAccelMps2 != null) {
            accelEast = sample.eastAccelMps2.toDouble()
            accelNorth = sample.northAccelMps2.toDouble()
            accelAt = sample.elapsedNanos
        }
        val axis = walkingAxis.add(sample)
        if (axis != null && !context.mounted && options.useWalkingAxis && onFoot()) measureAxis(axis)
    }

    override fun onHeading(sample: HeadingSample) {
        propagate(sample.elapsedNanos)
        val azimuth = Math.toRadians(sample.azimuthDeg.toDouble())
        val accuracy = (sample.accuracyDeg ?: DEFAULT_COMPASS_ACCURACY_DEG).toDouble()
        val sigma = Math.toRadians(max(accuracy, MIN_COMPASS_SIGMA_DEG) * if (context.mounted) MOUNTED_COMPASS_FACTOR else 1.0)
        var change: PoseTracker.Change? = null
        if (sample.upX != null && sample.upY != null && sample.upZ != null) {
            upY = sample.upY.toDouble()
            upZ = sample.upZ.toDouble()
            change = pose.add(sample.elapsedNanos, sample.upX.toDouble(), upY, upZ)
        }
        if (change != null) {
            poseChanges++
            walkingAxis.reset()
            val before = history.lastOrNull { it.elapsedNanos <= change.startedNanos } ?: history.firstOrNull()
            if (headingKnown && before != null) {
                val extra = Math.toRadians(if (context.mounted) MOUNTED_RESEAT_SIGMA_DEG else PICKUP_SIGMA_DEG)
                setAngles(azimuth, sigma * sigma, before.radians, before.variance + extra * extra)
                yawKnown = options.useCompass
            } else {
                yawKnown = false
            }
        }
        if (options.useCompass) measureYaw(azimuth, sigma)
        applyViewingPrior(sample.elapsedNanos)
    }

    override fun onContext(sample: ContextSample) {
        context = sample
        pose.thresholdDeg = if (sample.mounted) PoseTracker.MOUNTED_THRESHOLD_DEG else PoseTracker.CARRIED_THRESHOLD_DEG
    }

    override fun advance(elapsedNanos: Long): GnssEstimate? {
        if (!initialised || lastFix == null) return null
        propagate(elapsedNanos)
        return output().also { estimate = it }
    }

    // ---- heading measurements ----

    private fun travel() = wrap(x[PSI] - x[M])

    private fun travelVariance() = p[PSI * N + PSI] + p[M * N + M] - 2 * p[PSI * N + M]

    /** Sets both angles from independent knowledge of the yaw and of the direction of travel. */
    private fun setAngles(yaw: Double, yawVariance: Double, direction: Double, directionVariance: Double) {
        for (i in 0 until N) {
            p[PSI * N + i] = 0.0
            p[i * N + PSI] = 0.0
            p[M * N + i] = 0.0
            p[i * N + M] = 0.0
        }
        x[PSI] = wrap(yaw)
        x[M] = wrap(yaw - direction)
        p[PSI * N + PSI] = yawVariance
        p[M * N + M] = yawVariance + directionVariance
        p[PSI * N + M] = yawVariance
        p[M * N + PSI] = yawVariance
    }

    private fun measureYaw(measured: Double, sigma: Double) {
        val variance = sigma * sigma
        if (!yawKnown) {
            if (headingKnown) setAngles(measured, variance, travel(), travelVariance())
            else setAngles(measured, variance, measured, Math.PI * Math.PI)
            yawKnown = true
            compassRejections = 0
            return
        }
        val applied = update(doubleArrayOf(wrap(measured - x[PSI])), arrayOf(unit(PSI)), doubleArrayOf(variance)) { gate.passesScalar(it) }
        compassRejections = if (applied) 0 else compassRejections + 1
        // The compass insisting means the gyroscope lost the phone's direction, not that the user turned.
        if (compassRejections >= MAX_COMPASS_REJECTIONS) {
            yawKnown = false
            measureYaw(measured, sigma)
        }
    }

    /** A measurement of the direction of travel. */
    private fun measureDirection(measured: Double, sigma: Double) {
        val variance = sigma * sigma
        if (headingKnown) {
            val h = DoubleArray(N).also {
                it[PSI] = 1.0
                it[M] = -1.0
            }
            val applied = update(doubleArrayOf(wrap(measured - travel())), arrayOf(h), doubleArrayOf(variance)) { gate.passesScalar(it) }
            directionRejections = if (applied) 0 else directionRejections + 1
            if (applied || directionRejections < MAX_DIRECTION_REJECTIONS) return
        }
        val yaw = if (yawKnown) x[PSI] else measured
        val yawVariance = if (yawKnown) p[PSI * N + PSI] else Math.PI * Math.PI
        setAngles(yaw, yawVariance, measured, variance)
        headingKnown = true
        directionRejections = 0
    }

    private fun measureCourse(sample: GnssSample) {
        val bearing = sample.bearingDeg ?: return
        val speed = sample.speedMps ?: return
        if (!options.useGnssCourse) return
        val accuracy = sample.bearingAccuracyDeg
        val minimum = when {
            accuracy == null -> MIN_COURSE_SPEED_MPS
            context.mounted -> MOUNTED_COURSE_SPEED_MPS
            else -> CARRIED_COURSE_SPEED_MPS
        }
        if (speed < minimum || accuracy != null && accuracy > MAX_COURSE_ACCURACY_DEG) return
        val floor = if (context.mounted) MIN_COURSE_SIGMA_DEG else CARRIED_COURSE_SIGMA_DEG
        val sigma = max((accuracy ?: DEFAULT_COURSE_SIGMA_DEG).toDouble(), floor)
        measureDirection(Math.toRadians(bearing.toDouble()), Math.toRadians(sigma))
    }

    private fun measureDisplacement(sample: GnssSample, sigma: Double) {
        if (abs(turnedSmooth - turnedAtAnchor) > MAX_STRETCH_TURN) {
            displacement.reset()
            turnedAtAnchor = turnedSmooth
        }
        val course = displacement.add(sample.latitude, sample.longitude, sigma, sample.elapsedNanos) ?: return
        turnedAtAnchor = turnedSmooth
        if (options.useGnssCourse) measureDirection(Math.toRadians(course.courseDeg), Math.toRadians(course.sigmaDeg))
    }

    /**
     * Steps only tell the walking direction at walking pace. A bus or car vibrates at step-like rates, and the filter
     * knows its speed well enough to tell; without a known speed it assumes walking, since that is what it is for.
     */
    private fun onFoot(): Boolean {
        if (!initialised) return true
        val speedKnown = sqrt(p[V * N + V]) <= MAX_REPORTED_SPEED_SIGMA
        return !(speedKnown && x[V] > MAX_WALKING_SPEED_MPS)
    }

    /** The axis has two directions; take the one nearer the current estimate, if that is good enough to choose. */
    private fun measureAxis(axis: WalkingAxis.Axis) {
        if (!headingKnown || travelVariance() > MAX_AMBIGUITY_VARIANCE) return
        val one = Math.toRadians(axis.axisDeg)
        val other = wrap(one + Math.PI)
        val measured = if (abs(wrap(one - travel())) <= abs(wrap(other - travel()))) one else other
        measureDirection(measured, Math.toRadians(axis.sigmaDeg))
    }

    /** Someone looking at a carried phone holds its forward axis roughly where they are going. */
    private fun applyViewingPrior(at: Long) {
        if (!context.viewing || context.mounted || !yawKnown) return
        if (upY < VIEWING_MIN_UP_Y || upZ !in VIEWING_UP_Z) return
        if (headingKnown && travelVariance() <= VIEWING_ENOUGH_VARIANCE) return
        if (at - lastViewingPriorAt < VIEWING_INTERVAL_NANOS) return
        lastViewingPriorAt = at
        val sigma = Math.toRadians(VIEWING_SIGMA_DEG)
        measureDirection(x[PSI], sigma)
    }

    // ---- model ----

    /** Restarts position and speed at [sample]. The angles live on: they do not depend on where the origin is. */
    private fun start(sample: GnssSample, sigma: Double) {
        originLatitude = sample.latitude
        originLongitude = sample.longitude
        x[E] = 0.0
        x[NORTH] = 0.0
        for (i in 0 until N) for (j in 0 until N) if (i <= V || j <= V) p[i * N + j] = 0.0
        p[E * N + E] = sigma * sigma
        p[NORTH * N + NORTH] = sigma * sigma
        val speed = sample.speedMps?.toDouble()
        if (speed != null) {
            x[V] = if (speed < STANDING_SPEED_MPS) 0.0 else speed
            val sd = if (speed < STANDING_SPEED_MPS) STANDING_SPEED_SIGMA else (sample.speedAccuracyMps?.toDouble() ?: UNKNOWN_SPEED_SIGMA)
            p[V * N + V] = max(sd, MIN_SPEED_SIGMA).let { it * it }
        } else {
            x[V] = 0.0
            p[V * N + V] = UNKNOWN_VELOCITY_VARIANCE
        }
        initialised = true
    }

    /** Applies the position, speed and course of [sample]; false when the fix was rejected as an outlier. */
    private fun fuse(sample: GnssSample, sigma: Double): Boolean {
        val speed = sample.speedMps
        val standing = speed != null && speed < STANDING_SPEED_MPS
        val de = metresEast(sample.longitude) - x[E]
        val dn = metresNorth(sample.latitude) - x[NORTH]
        val priorVariance = (p[E * N + E] + p[NORTH * N + NORTH]) / 2
        val noise = sigma * sigma * optimism * if (standing) STANDING_DRIFT_FACTOR else 1.0
        val applied = update(
            doubleArrayOf(de, dn), arrayOf(unit(E), unit(NORTH)), doubleArrayOf(noise, noise), position = true,
        ) { gate.passesPosition(it) }
        if (!applied) {
            if (!gate.persists(metresEast(sample.longitude), metresNorth(sample.latitude), sample.elapsedNanos, sigma, speed)) {
                return false
            }
            start(sample, sigma)
            return true
        }
        optimism = (OPTIMISM_MEMORY * optimism +
            (1 - OPTIMISM_MEMORY) * (de * de + dn * dn) / (priorVariance + sigma * sigma) / 2.0).coerceIn(1.0, MAX_OPTIMISM)

        if (options.useGnssSpeed && speed != null) {
            val sd = if (standing) STANDING_SPEED_SIGMA else max(sample.speedAccuracyMps?.toDouble() ?: UNKNOWN_SPEED_SIGMA, MIN_SPEED_SIGMA)
            val measured = if (standing) 0.0 else speed.toDouble()
            update(doubleArrayOf(measured - x[V]), arrayOf(unit(V)), doubleArrayOf(sd * sd)) { gate.passesScalar(it) }
        }
        measureCourse(sample)
        return true
    }

    private fun gyroFresh(at: Long) = yawRateAt != Long.MIN_VALUE && at - yawRateAt < INERTIAL_FRESH_NANOS
    private fun accelFresh(at: Long) = accelAt != Long.MIN_VALUE && at - accelAt < INERTIAL_FRESH_NANOS

    private fun propagate(to: Long) {
        if (time == 0L || to - time > MAX_GAP_NANOS) {
            // Nothing is known about what happened in between, so neither direction survives.
            if (time != 0L) {
                headingKnown = false
                yawKnown = false
                history.clear()
                displacement.reset()
            }
            time = to
            return
        }
        while (time < to) {
            val step = min(to - time, MAX_STEP_NANOS)
            step(step / NANOS_PER_SECOND)
            time += step
        }
        val newest = history.lastOrNull()
        if (headingKnown && (newest == null || time - newest.elapsedNanos >= HISTORY_INTERVAL_NANOS)) {
            history.addLast(Direction(time, travel(), travelVariance()))
            if (history.size > HISTORY_SIZE) history.removeFirst()
        }
    }

    private fun step(h: Double) {
        val standing = x[V] < STANDING_SPEED_MPS
        val gyro = options.useGyro && gyroFresh(time)
        val accelerating = options.useAccelerometer && accelFresh(time)
        val rate = if (gyro) yawRate - x[B] else 0.0
        turned += rate * h
        turnedSmooth += (turned - turnedSmooth) * (h / (TURN_SMOOTHING_S + h))
        // Without a direction the speed cannot move the position; it only makes it less certain.
        val v = if (headingKnown) x[V] else 0.0
        val direction = travel()
        val mid = direction + rate * h / 2
        val sinMid = sin(mid)
        val cosMid = cos(mid)
        val forwardAccel = if (accelerating && headingKnown) accelEast * sin(direction) + accelNorth * cos(direction) else 0.0

        val f = identity()
        if (headingKnown) {
            f[E * N + V] = sinMid * h
            f[NORTH * N + V] = cosMid * h
        }
        f[E * N + PSI] = v * cosMid * h
        f[E * N + M] = -v * cosMid * h
        f[NORTH * N + PSI] = -v * sinMid * h
        f[NORTH * N + M] = v * sinMid * h
        if (gyro) {
            f[E * N + B] = -v * cosMid * h * h / 2
            f[NORTH * N + B] = v * sinMid * h * h / 2
            f[PSI * N + B] = -h
        }
        if (accelerating && headingKnown) {
            val slope = (accelEast * cos(direction) - accelNorth * sin(direction)) * h
            f[V * N + PSI] = slope
            f[V * N + M] = -slope
        }

        x[E] += v * sinMid * h
        x[NORTH] += v * cosMid * h
        x[PSI] = wrap(x[PSI] + rate * h)
        x[V] = max(0.0, x[V] + forwardAccel * h)

        val q = DoubleArray(N * N)
        val lost = if (headingKnown) 0.0 else 2 * x[V] * x[V]
        q[E * N + E] = (POSITION_NOISE + lost) * h
        q[NORTH * N + NORTH] = (POSITION_NOISE + lost) * h
        val speedNoise = if (standing) STANDING_PROCESS_NOISE else options.processNoise * if (accelerating) ACCEL_AIDED_FACTOR else 1.0
        q[V * N + V] = speedNoise * h
        val yawNoise = when {
            gyro -> GYRO_ANGLE_RANDOM_WALK
            standing -> STANDING_HEADING_NOISE
            else -> UNAIDED_HEADING_NOISE
        }
        q[PSI * N + PSI] = yawNoise * yawNoise * h
        val drift = if (context.mounted) MOUNTED_DRIFT else CARRIED_DRIFT
        q[M * N + M] = drift * drift * h
        q[B * N + B] = BIAS_RANDOM_WALK * BIAS_RANDOM_WALK * h
        p = add(multiply(multiply(f, p), transpose(f)), q)
        // A yaw that nothing measures must not grow without bound.
        p[PSI * N + PSI] = min(p[PSI * N + PSI], MAX_ANGLE_VARIANCE)
        p[M * N + M] = min(p[M * N + M], MAX_ANGLE_VARIANCE)
    }

    /**
     * One Kalman update with innovation [y], measurement matrix [h] and diagonal noise [r]. Returns false, changing
     * nothing, when [accept] rejects its normalised innovation squared.
     */
    private fun update(
        y: DoubleArray,
        h: Array<DoubleArray>,
        r: DoubleArray,
        position: Boolean = false,
        accept: (Double) -> Boolean,
    ): Boolean {
        val m = y.size
        val pht = Array(N) { i -> DoubleArray(m) { k -> (0 until N).sumOf { j -> p[i * N + j] * h[k][j] } } }
        val s = Array(m) { a -> DoubleArray(m) { b -> (0 until N).sumOf { j -> h[a][j] * pht[j][b] } + if (a == b) r[a] else 0.0 } }
        val inverse = invert(s) ?: return false
        var value = 0.0
        for (a in 0 until m) for (b in 0 until m) value += y[a] * inverse[a][b] * y[b]
        if (position) nis = value
        if (!accept(value)) return false
        val k = Array(N) { i -> DoubleArray(m) { b -> (0 until m).sumOf { a -> pht[i][a] * inverse[a][b] } } }
        for (i in 0 until N) x[i] += (0 until m).sumOf { a -> k[i][a] * y[a] }
        x[PSI] = wrap(x[PSI])
        x[M] = wrap(x[M])
        x[V] = max(0.0, x[V])
        val ikh = identity()
        for (i in 0 until N) for (j in 0 until N) ikh[i * N + j] -= (0 until m).sumOf { a -> k[i][a] * h[a][j] }
        val krk = DoubleArray(N * N)
        for (i in 0 until N) for (j in 0 until N) krk[i * N + j] = (0 until m).sumOf { a -> k[i][a] * r[a] * k[j][a] }
        p = add(multiply(multiply(ikh, p), transpose(ikh)), krk)
        return true
    }

    private fun output(): GnssEstimate {
        val fix = lastFix!!
        val positionSigma = sqrt((p[E * N + E] + p[NORTH * N + NORTH]) / 2)
        val speedSigma = sqrt(p[V * N + V])
        val speedKnown = speedSigma <= MAX_REPORTED_SPEED_SIGMA
        val headingSigmaDeg = Math.toDegrees(sqrt(travelVariance().coerceAtLeast(0.0)))
        val headingShown = headingKnown && headingSigmaDeg <= MAX_REPORTED_HEADING_SIGMA_DEG
        val standing = x[V] < STANDING_SPEED_MPS
        return GnssEstimate(
            latitude = originLatitude + x[NORTH] / METRES_PER_DEGREE,
            longitude = originLongitude + x[E] / (METRES_PER_DEGREE * cos(Math.toRadians(originLatitude))),
            // Never claim to be better than the receiver does: its errors are correlated in time.
            horizontalSigmaM = max(positionSigma, reportedSigma * sqrt(optimism)),
            altitudeM = fix.altitudeM,
            verticalSigmaM = fix.verticalAccuracyM?.takeIf { it > 0f }?.toDouble(),
            speedMps = x[V].takeIf { speedKnown },
            speedSigmaMps = max(speedSigma, fix.speedAccuracyMps?.toDouble() ?: 0.0).takeIf { speedKnown },
            headingDeg = degrees360(travel()).takeIf { headingShown },
            headingSigmaDeg = headingSigmaDeg.takeIf { headingShown },
            utcMs = fix.utcMs + (time - fix.elapsedNanos) / 1_000_000L,
            elapsedNanos = time,
            fixElapsedNanos = fix.elapsedNanos,
            provider = fix.provider,
            mock = fix.mock,
            fixType = fix.fixType,
            yawRateDegPerS = if (options.useGyro && !standing && gyroFresh(time)) Math.toDegrees(yawRate - x[B]) else null,
            smoothed = true,
            processNoise = options.processNoise,
        )
    }

    private fun sigmaOf(sample: GnssSample): Double {
        val radius = sample.horizontalAccuracyM?.takeIf { it > 0f }?.toDouble()
            ?: if (sample.provider.precise) UNKNOWN_PRECISE_RADIUS_M else UNKNOWN_NETWORK_RADIUS_M
        return Confidence.sigmaFromRadius68(radius).coerceAtLeast(MIN_SIGMA_M)
    }

    private fun metresEast(longitude: Double) =
        (longitude - originLongitude) * METRES_PER_DEGREE * cos(Math.toRadians(originLatitude))

    private fun metresNorth(latitude: Double) = (latitude - originLatitude) * METRES_PER_DEGREE

    // ---- small dense matrices, row-major N x N ----

    private fun identity() = DoubleArray(N * N).also { for (i in 0 until N) it[i * N + i] = 1.0 }

    private fun unit(index: Int) = DoubleArray(N).also { it[index] = 1.0 }

    private fun multiply(a: DoubleArray, b: DoubleArray) = DoubleArray(N * N).also { c ->
        for (i in 0 until N) for (k in 0 until N) {
            val aik = a[i * N + k]
            if (aik != 0.0) for (j in 0 until N) c[i * N + j] += aik * b[k * N + j]
        }
    }

    private fun transpose(a: DoubleArray) = DoubleArray(N * N) { a[(it % N) * N + it / N] }

    private fun add(a: DoubleArray, b: DoubleArray) = DoubleArray(N * N) { a[it] + b[it] }

    private fun invert(s: Array<DoubleArray>): Array<DoubleArray>? = when (s.size) {
        1 -> s[0][0].takeIf { it > 0 }?.let { arrayOf(doubleArrayOf(1 / it)) }
        else -> {
            val det = s[0][0] * s[1][1] - s[0][1] * s[1][0]
            if (det <= 0 || s[0][0] <= 0) null
            else arrayOf(doubleArrayOf(s[1][1] / det, -s[0][1] / det), doubleArrayOf(-s[1][0] / det, s[0][0] / det))
        }
    }

    private fun degrees360(radians: Double) = (Math.toDegrees(radians) + 360.0) % 360.0

    private fun wrap(angle: Double) = atan2(sin(angle), cos(angle))

    private companion object {
        const val N = 6
        const val E = 0
        const val NORTH = 1
        const val V = 2
        const val PSI = 3
        const val B = 4
        const val M = 5

        const val NANOS_PER_SECOND = 1_000_000_000.0
        const val MAX_STEP_NANOS = 100_000_000L
        const val INERTIAL_FRESH_NANOS = 500_000_000L
        const val NETWORK_AFTER_NANOS = 5_000_000_000L
        const val RESTART_AFTER_NANOS = 10_000_000_000L
        const val UNKNOWN_PRECISE_RADIUS_M = 10.0
        const val UNKNOWN_NETWORK_RADIUS_M = 50.0
        const val MIN_SIGMA_M = 1.0
        const val WEAK_SIGNAL_FACTOR = 1.5
        const val MAX_OPTIMISM = 9.0
        const val OPTIMISM_MEMORY = 0.9
        const val STANDING_SPEED_MPS = 0.5
        const val STANDING_SPEED_SIGMA = 0.3
        const val STANDING_PROCESS_NOISE = 0.1
        const val STANDING_DRIFT_FACTOR = 4.0
        const val STANDING_HEADING_NOISE = 0.01
        const val MIN_SPEED_SIGMA = 0.2
        const val UNKNOWN_SPEED_SIGMA = 1.0
        const val UNKNOWN_VELOCITY_VARIANCE = 25.0
        const val MAX_REPORTED_SPEED_SIGMA = 3.0
        /** Above this, vibration is not a gait. */
        const val MAX_WALKING_SPEED_MPS = 3.0
        const val MAX_REPORTED_HEADING_SIGMA_DEG = 90.0
        const val MIN_COURSE_SPEED_MPS = 2.0
        const val DEFAULT_COURSE_SIGMA_DEG = 10f
        const val MIN_COURSE_SIGMA_DEG = 3.0

        const val POSITION_NOISE = 0.01
        const val ACCEL_AIDED_FACTOR = 0.3
        const val GYRO_ANGLE_RANDOM_WALK = 0.01
        const val UNAIDED_HEADING_NOISE = 0.1
        const val BIAS_RANDOM_WALK = 2e-4
        const val BIAS_INITIAL_VARIANCE = 4e-4

        const val DEFAULT_COMPASS_ACCURACY_DEG = 15f
        const val MIN_COMPASS_SIGMA_DEG = 5.0
        const val MOUNTED_COMPASS_FACTOR = 2.0
        const val MAX_COMPASS_REJECTIONS = 5
        const val MAX_DIRECTION_REJECTIONS = 3
        const val CARRIED_COURSE_SPEED_MPS = 0.8
        const val MOUNTED_COURSE_SPEED_MPS = 1.5
        const val CARRIED_COURSE_SIGMA_DEG = 10.0
        const val MAX_COURSE_ACCURACY_DEG = 45f
        /** Drift of the misalignment in rad per square root of a second: about 2 and 0.1 degrees. */
        const val CARRIED_DRIFT = 0.035
        const val MOUNTED_DRIFT = 0.0017
        const val PICKUP_SIGMA_DEG = 30.0
        const val MOUNTED_RESEAT_SIGMA_DEG = 10.0
        const val MAX_ANGLE_VARIANCE = Math.PI * Math.PI
        /** 60 degrees: beyond that the estimate cannot tell forward from backward. */
        const val MAX_AMBIGUITY_VARIANCE = 1.0966
        const val VIEWING_SIGMA_DEG = 25.0
        /** 30 degrees: a better heading than this does not need the viewing prior. */
        const val VIEWING_ENOUGH_VARIANCE = 0.2742
        const val VIEWING_INTERVAL_NANOS = 1_000_000_000L
        const val VIEWING_MIN_UP_Y = 0.2
        /** Screen tilted 15 to 80 degrees from lying flat. */
        val VIEWING_UP_Z = 0.17..0.97
        const val MAX_STRETCH_TURN = 0.6
        const val TURN_SMOOTHING_S = 2.0
        const val HISTORY_INTERVAL_NANOS = 500_000_000L
        const val HISTORY_SIZE = 12
        const val MAX_GAP_NANOS = 60_000_000_000L
    }
}
