package org.opentrafficmap.citstogo.gnss

/**
 * The line format of a position recording. It is the debug log's `GNSS ...` line, extended with the other
 * measurements, so that [GnssSample.parse] still reads old logs. Lines this does not know are skipped, which lets
 * recordings carry extra information (options, filter output) that replay ignores.
 */
internal object PotiLog {
    const val HEADER = "POTI 2"

    fun format(m: PositionMeasurement): String = when (m) {
        is GnssSample -> m.toLogLine()
        is ImuSample -> "IMU elapsed=${m.elapsedNanos} yaw=${m.yawRateRadS} ae=${m.eastAccelMps2} an=${m.northAccelMps2} au=${m.upAccelMps2}"
        is HeadingSample -> "HDG elapsed=${m.elapsedNanos} az=${m.azimuthDeg} acc=${m.accuracyDeg} " +
            "gx=${m.upX} gy=${m.upY} gz=${m.upZ}"
        is ContextSample -> "CTX elapsed=${m.elapsedNanos} mounted=${m.mounted} viewing=${m.viewing}"
        is SatelliteSample -> "SAT elapsed=${m.elapsedNanos} visible=${m.summary.visible} used=${m.summary.used} " +
            "cn0=${m.summary.strongestCn0DbHz} dual=${m.summary.dualFrequency}"
    }

    /** Null for lines that are not measurements. */
    fun parse(line: String): PositionMeasurement? {
        GnssSample.parse(line)?.let { return it }
        val tag = listOf("IMU", "HDG", "SAT", "CTX").firstOrNull { line.contains("$it elapsed=") } ?: return null
        val values = line.substring(line.indexOf("$tag elapsed=") + tag.length).trim().split(' ')
            .mapNotNull { it.split('=', limit = 2).takeIf { pair -> pair.size == 2 } }
            .associate { it[0] to it[1] }
        val elapsed = values["elapsed"]?.toLongOrNull() ?: return null
        return when (tag) {
            "IMU" -> ImuSample(
                elapsed, values["yaw"]?.toFloatOrNull(), values["ae"]?.toFloatOrNull(), values["an"]?.toFloatOrNull(),
                values["au"]?.toFloatOrNull(),
            )
            "HDG" -> HeadingSample(
                elapsed, values["az"]?.toFloatOrNull() ?: return null, values["acc"]?.toFloatOrNull(),
                values["gx"]?.toFloatOrNull(), values["gy"]?.toFloatOrNull(), values["gz"]?.toFloatOrNull(),
            )
            "CTX" -> ContextSample(elapsed, values["mounted"] == "true", values["viewing"] == "true")
            else -> SatelliteSample(
                elapsed,
                SatelliteSummary(
                    visible = values["visible"]?.toIntOrNull() ?: return null,
                    used = values["used"]?.toIntOrNull() ?: return null,
                    strongestCn0DbHz = values["cn0"]?.toFloatOrNull(),
                    dualFrequency = values["dual"] == "true",
                ),
            )
        }
    }

    fun parseAll(lines: Sequence<String>): List<PositionMeasurement> = lines.mapNotNull(::parse).toList()
}
