package org.opentrafficmap.citstogo.gnss

/**
 * Switches for the parts of the PoTi node, for finding out what each contributes. Only honoured while the debug menu is
 * enabled; the defaults are the normal behaviour. The filter choice here only picks between the two real filters:
 * "raw" is the user-facing "Smooth position" switch.
 */
data class PotiDebugOptions(
    val filter: FilterKind = FilterKind.ConstantVelocity,
    val useGyro: Boolean = true,
    val useAccelerometer: Boolean = false,
    val useCompass: Boolean = true,
    val useGnssCourse: Boolean = true,
    val useGnssSpeed: Boolean = true,
    val useWalkingAxis: Boolean = true,
    val gateEnabled: Boolean = true,
    val gateScale: Double = 1.0,
    val acceptFused: Boolean = true,
    val acceptGnss: Boolean = true,
    val acceptNetwork: Boolean = true,
    val acceptMock: Boolean = true,
) {
    fun filterOptions(processNoise: Double) = FilterOptions(
        processNoise = processNoise,
        gateEnabled = gateEnabled,
        gateScale = gateScale,
        useGyro = useGyro,
        useAccelerometer = useAccelerometer,
        useCompass = useCompass,
        useGnssCourse = useGnssCourse,
        useGnssSpeed = useGnssSpeed,
        useWalkingAxis = useWalkingAxis,
    )

    /** Whether a fix from this provider, mock or real, may reach the filter. */
    fun accepts(sample: GnssSample): Boolean = (sample.mock.not() || acceptMock) && when (sample.provider) {
        GnssProvider.Fused -> acceptFused
        GnssProvider.Gnss -> acceptGnss
        GnssProvider.Network -> acceptNetwork
    }

    /** Whether the filter wants IMU or compass samples at all. */
    val needsMotion: Boolean get() = filter == FilterKind.Ekf && (useGyro || useAccelerometer || useCompass || useWalkingAxis)

    fun encode(): String = listOf(
        "filter=$filter", "gyro=$useGyro", "accel=$useAccelerometer", "compass=$useCompass", "course=$useGnssCourse",
        "speed=$useGnssSpeed", "pca=$useWalkingAxis", "gate=$gateEnabled", "gateScale=$gateScale", "fused=$acceptFused", "gnss=$acceptGnss",
        "network=$acceptNetwork", "mock=$acceptMock",
    ).joinToString(";")

    companion object {
        /** Unknown or missing keys keep their defaults, so stored values survive added options. */
        fun decode(text: String?): PotiDebugOptions {
            val values = text.orEmpty().split(';').mapNotNull { it.split('=', limit = 2).takeIf { pair -> pair.size == 2 } }
                .associate { it[0] to it[1] }
            val d = PotiDebugOptions()
            fun flag(key: String, default: Boolean) = values[key]?.toBooleanStrictOrNull() ?: default
            return PotiDebugOptions(
                filter = FilterKind.entries.firstOrNull { it.name == values["filter"] && it != FilterKind.Raw } ?: d.filter,
                useGyro = flag("gyro", d.useGyro),
                useAccelerometer = flag("accel", d.useAccelerometer),
                useCompass = flag("compass", d.useCompass),
                useGnssCourse = flag("course", d.useGnssCourse),
                useGnssSpeed = flag("speed", d.useGnssSpeed),
                useWalkingAxis = flag("pca", d.useWalkingAxis),
                gateEnabled = flag("gate", d.gateEnabled),
                gateScale = values["gateScale"]?.toDoubleOrNull()?.coerceIn(MIN_GATE_SCALE, MAX_GATE_SCALE) ?: d.gateScale,
                acceptFused = flag("fused", d.acceptFused),
                acceptGnss = flag("gnss", d.acceptGnss),
                acceptNetwork = flag("network", d.acceptNetwork),
                acceptMock = flag("mock", d.acceptMock),
            )
        }

        const val MIN_GATE_SCALE = 0.25
        const val MAX_GATE_SCALE = 8.0
    }
}
