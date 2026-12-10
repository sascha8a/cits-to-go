package org.opentrafficmap.citstogo.gnss

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Not a regression test: replays a private recording through the EKF and prints how far its heading is from the
 * direction actually travelled. Runs only when `POTI_RECORDING` names a file or directory; recordings are location
 * tracks and are never committed.
 */
class PotiRecordingCheck {
    @Test
    fun printHeadingErrors() {
        val path = System.getenv("POTI_RECORDING")
        assumeTrue(path != null)
        val root = File(path!!)
        val report = StringBuilder()
        (if (root.isDirectory) root.listFiles()!!.sorted() else listOf(root)).forEach { file ->
            val measurements = file.useLines { PotiLog.parseAll(it) }.sortedBy { it.elapsedNanos }
            val filter = EkfFilter()
            val headings = mutableListOf<Pair<Long, Double?>>()
            var satellites: SatelliteSummary? = null
            for (m in measurements) {
                when (m) {
                    is GnssSample -> filter.onFix(m, satellites)
                    is ImuSample -> filter.onImu(m)
                    is HeadingSample -> filter.onHeading(m)
                    is ContextSample -> filter.onContext(m)
                    is SatelliteSample -> satellites = m.summary
                }
                val last = headings.lastOrNull()?.first
                if (last == null || m.elapsedNanos - last >= 1_000_000_000L) {
                    headings += m.elapsedNanos to filter.advance(m.elapsedNanos)?.headingDeg
                }
            }
            report.appendLine(file.name)
            var anchor: GnssSample? = null
            for (fix in measurements.filterIsInstance<GnssSample>()) {
                val from = anchor ?: fix.also { anchor = it }
                val east = (fix.longitude - from.longitude) * METRES_PER_DEGREE * cos(Math.toRadians(from.latitude))
                val north = (fix.latitude - from.latitude) * METRES_PER_DEGREE
                if (hypot(east, north) < 40.0) continue
                val travelled = (Math.toDegrees(atan2(east, north)) + 360) % 360
                val during = headings.filter { it.first in from.elapsedNanos..fix.elapsedNanos }
                val errors = during.mapNotNull { it.second }.map { (it - travelled + 540) % 360 - 180 }.sortedBy { kotlin.math.abs(it) }
                report.appendLine(
                    "  %.0f m bearing %.0f: heading known %d/%d s, median error %s".format(
                        hypot(east, north), travelled, errors.size, during.size,
                        errors.getOrNull(errors.size / 2)?.let { "%.0f".format(it) } ?: "-",
                    ),
                )
                anchor = fix
            }
        }
        println(report)
        System.getenv("POTI_REPORT")?.let { File(it).writeText(report.toString()) }
    }
}
