package org.opentrafficmap.citstogo.gnss

enum class DebugPoseId {
    /** A fix from the precise provider, as reported. */
    RawFix,

    /** A fix from the network provider. */
    NetworkFix,

    /** A fix the filter or a switch did not use. */
    Rejected,

    /** What the filter estimates now. */
    Filtered,
}

/** One position the node saw or computed, for drawing next to the others. */
data class DebugPose(
    val id: DebugPoseId,
    val latitude: Double,
    val longitude: Double,
    /** One standard deviation per axis, null when unknown. */
    val sigmaM: Double?,
    val headingDeg: Double?,
    val elapsedNanos: Long,
    /** One standard deviation of [headingDeg], null when unknown. */
    val headingSigmaDeg: Double? = null,
    /** The filter's own covariance, which only the filtered pose has; [sigmaM] is what the app reports. */
    val covariance: PositionCovariance? = null,
)

/** What the node shows consumers that want to draw or print its inner workings; null unless the debug menu is on. */
data class PotiDebug(
    /** The latest pose of each kind. */
    val poses: List<DebugPose> = emptyList(),
    /** Recent fixes, filtered poses and rejections, oldest first. */
    val trail: List<DebugPose> = emptyList(),
    val diagnostics: FilterDiagnostics = FilterDiagnostics(),
    val imuRateHz: Int = 0,
)

/** What an active position recording has written so far. */
data class RecordingInfo(val fileName: String, val lines: Long, val bytes: Long, val dropped: Long)

/** Keeps the poses of the last [maxAgeNanos], at most [capacity]. */
internal class DebugTrail(private val capacity: Int = 300, private val maxAgeNanos: Long = 60_000_000_000L) {
    private val poses = ArrayDeque<DebugPose>()
    private val latest = LinkedHashMap<DebugPoseId, DebugPose>()

    fun add(pose: DebugPose, inTrail: Boolean = true) {
        latest[pose.id] = pose
        if (!inTrail) return
        poses.addLast(pose)
        while (poses.size > capacity || poses.first().elapsedNanos < pose.elapsedNanos - maxAgeNanos) poses.removeFirst()
    }

    fun clear() {
        poses.clear()
        latest.clear()
    }

    fun snapshot(diagnostics: FilterDiagnostics, imuRateHz: Int) =
        PotiDebug(latest.values.toList(), poses.toList(), diagnostics, imuRateHz)
}
