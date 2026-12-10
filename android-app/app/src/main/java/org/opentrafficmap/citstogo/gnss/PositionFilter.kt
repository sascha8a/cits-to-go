package org.opentrafficmap.citstogo.gnss

enum class FilterKind {
    /** Fixes pass through as the providers report them. */
    Raw,

    /** Constant-velocity Kalman filter on position and Doppler velocity. */
    ConstantVelocity,

    /** Extended Kalman filter fusing fixes with gyroscope, accelerometer and compass. */
    Ekf,
}

/** What a filter may be told to do differently; all parts default to the normal behaviour. */
data class FilterOptions(
    /** Expected acceleration as a noise density in m²/s³ (from the vehicle profile). */
    val processNoise: Double = GnssEstimator.DEFAULT_PROCESS_NOISE,
    val gateEnabled: Boolean = true,
    val gateScale: Double = 1.0,
    val useGyro: Boolean = true,
    val useAccelerometer: Boolean = false,
    val useCompass: Boolean = true,
    val useGnssCourse: Boolean = true,
    val useGnssSpeed: Boolean = true,
    /** Take the walking direction from the steps while the phone is carried. */
    val useWalkingAxis: Boolean = true,
)

/** The result of offering a fix: [estimate] is null when the fix was not used. */
data class FixResult(val estimate: GnssEstimate?, val nis: Double?)

/** Filter internals worth showing next to the estimate. */
data class FilterDiagnostics(
    val nis: Double? = null,
    val gyroBiasDegPerS: Double? = null,
    /** Direction the phone points, as the compass and gyroscope see it. */
    val deviceYawDeg: Double? = null,
    /** Angle from the direction of travel to the direction the phone points, and its standard deviation. */
    val misalignmentDeg: Double? = null,
    val misalignmentSigmaDeg: Double? = null,
    val walking: Boolean = false,
    val stepRateHz: Double = 0.0,
    /** Re-orientations of the phone noticed so far. */
    val poseChanges: Int = 0,
    /** Whether IMU samples are currently driving the prediction. */
    val imuActive: Boolean = false,
    /** The filter's own east/north position covariance, before the receiver's accuracy is applied as a floor. */
    val positionCovariance: PositionCovariance? = null,
)

/**
 * Turns measurements into [GnssEstimate]s. Implementations are pure Kotlin and not thread-safe; the node serialises
 * calls. New filters (a smoother, a factor graph) implement this and are listed in [FilterKind].
 */
interface PositionFilter {
    val kind: FilterKind

    /** The estimate at the time of the latest accepted fix. */
    val estimate: GnssEstimate?

    val diagnostics: FilterDiagnostics

    fun configure(options: FilterOptions)

    fun onFix(sample: GnssSample, satellites: SatelliteSummary?): FixResult

    fun onImu(sample: ImuSample) = Unit

    fun onHeading(sample: HeadingSample) = Unit

    fun onContext(sample: ContextSample) = Unit

    /** The estimate carried forward to [elapsedNanos] by the inertial prediction; null when there is none. */
    fun advance(elapsedNanos: Long): GnssEstimate? = null

    fun reset()
}

/** The Kalman filter of [GnssEstimator] behind the [PositionFilter] interface; with [smoothing] off it passes fixes through. */
class ConstantVelocityFilter(smoothing: Boolean = true) : PositionFilter {
    private val estimator = GnssEstimator().also { it.smoothing = smoothing }

    override val kind get() = if (estimator.smoothing) FilterKind.ConstantVelocity else FilterKind.Raw
    override val estimate get() = estimator.estimate
    override val diagnostics
        get() = FilterDiagnostics(
            nis = estimator.lastNis,
            positionCovariance = estimator.positionVarianceM2?.let { PositionCovariance(it, it, 0.0) },
        )

    override fun configure(options: FilterOptions) {
        estimator.processNoise = options.processNoise
        estimator.gate.enabled = options.gateEnabled
        estimator.gate.scale = options.gateScale
    }

    override fun onFix(sample: GnssSample, satellites: SatelliteSummary?): FixResult {
        val estimate = estimator.add(sample, satellites)
        return FixResult(estimate, estimator.lastNis)
    }

    override fun reset() = estimator.reset()
}
