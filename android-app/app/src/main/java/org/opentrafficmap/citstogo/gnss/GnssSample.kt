package org.opentrafficmap.citstogo.gnss

enum class GnssProvider {
    Fused,
    Gnss,
    Network,
    ;

    /** Network fixes only fill in while there is nothing better. */
    val precise: Boolean get() = this != Network
}

/** One fix as a provider reported it, in SI units. Accuracies are 68 % values, null when not reported. */
data class GnssSample(
    val provider: GnssProvider,
    val latitude: Double,
    val longitude: Double,
    val altitudeM: Double? = null,
    val horizontalAccuracyM: Float? = null,
    val verticalAccuracyM: Float? = null,
    val speedMps: Float? = null,
    val speedAccuracyMps: Float? = null,
    val bearingDeg: Float? = null,
    val bearingAccuracyDeg: Float? = null,
    /** UTC of the fix, from the satellites for GNSS fixes. */
    val utcMs: Long,
    /** Monotonic time of the fix, for ages and prediction. */
    override val elapsedNanos: Long,
    val mock: Boolean = false,
    /** Null for the phone's own providers, which do not say. */
    val fixType: FixType? = null,
) : PositionMeasurement {
    /** One line of the debug log; [parse] reads it back, so that a recorded drive can be replayed in a test. */
    fun toLogLine(): String = "GNSS provider=$provider utc=$utcMs elapsed=$elapsedNanos lat=$latitude lon=$longitude " +
        "alt=$altitudeM hacc=$horizontalAccuracyM vacc=$verticalAccuracyM speed=$speedMps sacc=$speedAccuracyMps " +
        "bearing=$bearingDeg bacc=$bearingAccuracyDeg mock=$mock" + (fixType?.let { " fix=$it" } ?: "")

    companion object {
        /** Null for a line without a sample; anything before "GNSS " (time, level, source) is skipped. */
        fun parse(line: String): GnssSample? {
            val start = line.indexOf("GNSS provider=")
            if (start < 0) return null
            val values = line.substring(start + 5).split(' ')
                .mapNotNull { it.split('=', limit = 2).takeIf { pair -> pair.size == 2 } }
                .associate { it[0] to it[1] }
            return GnssSample(
                provider = GnssProvider.entries.firstOrNull { it.name == values["provider"] } ?: return null,
                latitude = values["lat"]?.toDoubleOrNull() ?: return null,
                longitude = values["lon"]?.toDoubleOrNull() ?: return null,
                altitudeM = values["alt"]?.toDoubleOrNull(),
                horizontalAccuracyM = values["hacc"]?.toFloatOrNull(),
                verticalAccuracyM = values["vacc"]?.toFloatOrNull(),
                speedMps = values["speed"]?.toFloatOrNull(),
                speedAccuracyMps = values["sacc"]?.toFloatOrNull(),
                bearingDeg = values["bearing"]?.toFloatOrNull(),
                bearingAccuracyDeg = values["bacc"]?.toFloatOrNull(),
                utcMs = values["utc"]?.toLongOrNull() ?: return null,
                elapsedNanos = values["elapsed"]?.toLongOrNull() ?: return null,
                mock = values["mock"] == "true",
                fixType = FixType.entries.firstOrNull { it.name == values["fix"] },
            )
        }
    }
}

/** What the GNSS receiver currently sees. */
data class SatelliteSummary(
    val visible: Int,
    val used: Int,
    /** Mean carrier-to-noise density of the strongest satellites used, in dB-Hz. */
    val strongestCn0DbHz: Float?,
    val dualFrequency: Boolean,
) {
    /** Few or weak satellites: the reported accuracy is then often too optimistic. */
    val weak: Boolean get() = used < 5 || (strongestCn0DbHz != null && strongestCn0DbHz < 25f)
}
