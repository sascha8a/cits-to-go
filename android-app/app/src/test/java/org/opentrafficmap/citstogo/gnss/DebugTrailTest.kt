package org.opentrafficmap.citstogo.gnss

import org.junit.Assert.assertEquals
import org.junit.Test

class DebugTrailTest {
    private fun pose(id: DebugPoseId, seconds: Int) = DebugPose(id, 48.0, 16.0, 1.0, null, seconds * 1_000_000_000L)

    @Test
    fun keepsTheLatestPoseOfEachKindAndTheRecentTrail() {
        val trail = DebugTrail(capacity = 10, maxAgeNanos = 5_000_000_000L)
        for (s in 0..10) trail.add(pose(DebugPoseId.RawFix, s))
        trail.add(pose(DebugPoseId.Filtered, 10))
        val debug = trail.snapshot(FilterDiagnostics(), 0)
        assertEquals(setOf(DebugPoseId.RawFix, DebugPoseId.Filtered), debug.poses.map { it.id }.toSet())
        assertEquals(5, debug.trail.first().elapsedNanos / 1_000_000_000L)
    }

    @Test
    fun capsTheTrailLength() {
        val trail = DebugTrail(capacity = 3)
        for (s in 0 until 10) trail.add(pose(DebugPoseId.RawFix, s))
        assertEquals(3, trail.snapshot(FilterDiagnostics(), 0).trail.size)
    }

    @Test
    fun poseUpdatesOutsideTheTrailOnlyMoveTheLatest() {
        val trail = DebugTrail()
        trail.add(pose(DebugPoseId.Filtered, 1), inTrail = false)
        val debug = trail.snapshot(FilterDiagnostics(), 0)
        assertEquals(1, debug.poses.size)
        assertEquals(0, debug.trail.size)
    }
}
