package org.opentrafficmap.citstogo.intersection

import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.ui.DevicePosition
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** The arm of [key] that the device is travelling on, or standing at. */
internal data class DriverApproach(
    val key: IntersectionKey,
    val laneIds: Set<Int>,
    /** Distance along the road to the stop line, smoothed; slightly negative just past it. */
    val distanceToStopLineM: Double,
)

/** @property position what to draw: snapped onto the approach, with a heading that holds while standing. */
internal data class DriverFix(val position: DevicePosition, val approach: DriverApproach?)

private const val CANDIDATE_RADIUS_M = 300.0
private const val UPSTREAM_EXTENSION_CM = 15_000f
private const val MIN_LATERAL_LIMIT_CM = 1_200.0
private const val MAX_LATERAL_LIMIT_CM = 2_500.0
private const val PEDESTRIAN_LATERAL_LIMIT_CM = 3_000.0
private const val MAX_PAST_STOP_LINE_CM = 500.0
private const val LEFT_BEHIND_CM = 800.0
private const val MAX_HEADING_DIFF_DEG = 45.0
private const val HEADING_SIGMA_DEG = 30.0
private const val MIN_ACCURACY_M = 4.0
private const val SCORE_MEMORY = 0.6
private const val SWITCH_MARGIN = 1.0
private const val MISSES_TO_RELEASE = 3
private const val BACKWARDS_TOLERANCE_M = 15.0

internal data class ApproachCandidate(
    val approach: Approach,
    /** Lower is better. */
    val cost: Double,
    val lateralCm: Double,
    val distanceToStopLineCm: Double,
)

/** The approaches that fit a single fix; stateless, see [ApproachTracker] for what keeps the match steady. */
internal fun approachCandidates(
    position: DevicePosition,
    headingDeg: Float?,
    maps: Collection<MapIntersection>,
    profile: SremProfile,
): List<ApproachCandidate> {
    val pedestrian = profile == SremProfile.PEDESTRIAN
    val accuracyM = maxOf(position.accuracyM?.toDouble() ?: MIN_ACCURACY_M, MIN_ACCURACY_M)
    val lateralLimit = if (pedestrian) {
        PEDESTRIAN_LATERAL_LIMIT_CM
    } else {
        (accuracyM * 150.0).coerceIn(MIN_LATERAL_LIMIT_CM, MAX_LATERAL_LIMIT_CM)
    }
    return maps
        .filter { it.distanceTo(position.latitudeE7, position.longitudeE7) <= CANDIDATE_RADIUS_M }
        .flatMap { map ->
            val point = map.positionInIntersectionCm(position.latitudeE7, position.longitudeE7)
            approaches(map, profile).mapNotNull { approach ->
                val nearest = approach.lanes.map { project(point, it.polyline(extend = !pedestrian)) }
                    .minBy { it.lateralCm }
                if (nearest.lateralCm > lateralLimit) return@mapNotNull null
                var cost = (nearest.lateralCm / (accuracyM * 100.0)).let { it * it }
                if (!pedestrian) {
                    if (nearest.pastStartCm > MAX_PAST_STOP_LINE_CM) return@mapNotNull null
                    if (headingDeg != null) {
                        val diff = angleDifferenceDeg(headingDeg.toDouble(), nearest.travelHeadingDeg)
                        if (diff > MAX_HEADING_DIFF_DEG) return@mapNotNull null
                        cost += (diff / HEADING_SIGMA_DEG).let { it * it }
                    }
                }
                ApproachCandidate(approach, cost, nearest.lateralCm, nearest.alongCm - nearest.pastStartCm)
            }
        }
}

private fun MapLane.polyline(extend: Boolean): List<Float2> {
    val points = nodes.map { Float2(it.xCm.toFloat(), it.yCm.toFloat()) }
    if (!extend) return points
    val last = points.last()
    val before = points[points.lastIndex - 1]
    val length = hypot((last.x - before.x).toDouble(), (last.y - before.y).toDouble())
    if (length < 1.0) return points
    val scale = UPSTREAM_EXTENSION_CM / length.toFloat()
    return points + Float2(last.x + (last.x - before.x) * scale, last.y + (last.y - before.y) * scale)
}

private data class PolylineProjection(
    val lateralCm: Double,
    /** Arc length from node 0 to the closest point. */
    val alongCm: Double,
    /** How far the point lies beyond node 0 in the direction of travel; 0 when it does not. */
    val pastStartCm: Double,
    /** Heading of travel (towards node 0) in degrees clockwise from north. */
    val travelHeadingDeg: Double,
)

private fun project(point: Float2, polyline: List<Float2>): PolylineProjection {
    var bestLateral = Double.MAX_VALUE
    var bestAlong = 0.0
    var bestSegment = 0
    var cumulative = 0.0
    for (i in 0 until polyline.size - 1) {
        val a = polyline[i]
        val b = polyline[i + 1]
        val dx = (b.x - a.x).toDouble()
        val dy = (b.y - a.y).toDouble()
        val len2 = dx * dx + dy * dy
        val t = if (len2 < 0.0001) 0.0 else (((point.x - a.x) * dx + (point.y - a.y) * dy) / len2).coerceIn(0.0, 1.0)
        val lateral = hypot(point.x - (a.x + dx * t), point.y - (a.y + dy * t))
        if (lateral < bestLateral) {
            bestLateral = lateral
            bestAlong = cumulative + kotlin.math.sqrt(len2) * t
            bestSegment = i
        }
        cumulative += kotlin.math.sqrt(len2)
    }
    // Travel runs from the upstream end towards node 0, i.e. against the node order.
    val first = polyline[0]
    val travelDx = (first.x - polyline[1].x).toDouble()
    val travelDy = (first.y - polyline[1].y).toDouble()
    val travelLen = hypot(travelDx, travelDy)
    val past = if (bestSegment == 0 && bestAlong < 1.0 && travelLen > 0.0) {
        (((point.x - first.x) * travelDx + (point.y - first.y) * travelDy) / travelLen).coerceAtLeast(0.0)
    } else {
        0.0
    }
    return PolylineProjection(bestLateral, bestAlong, past, segmentHeading(polyline, bestSegment))
}

private fun segmentHeading(polyline: List<Float2>, segment: Int): Double {
    val to = polyline[segment]
    val from = polyline[segment + 1]
    return (Math.toDegrees(atan2((to.x - from.x).toDouble(), (to.y - from.y).toDouble())) + 360.0) % 360.0
}

/** The point [distanceCm] before node 0, and the heading of travel there. Negative distances lie past node 0. */
private fun pointBeforeStopLine(polyline: List<Float2>, distanceCm: Double): Pair<Float2, Double> {
    var remaining = distanceCm
    for (i in 0 until polyline.size - 1) {
        val a = polyline[i]
        val b = polyline[i + 1]
        val length = a.distanceTo(b)
        if (length > 0.0 && (remaining <= length || i == polyline.size - 2)) {
            val t = (remaining / length).toFloat()
            return Float2(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t) to segmentHeading(polyline, i)
        }
        remaining -= length
    }
    return polyline[0] to segmentHeading(polyline, 0)
}

/**
 * Keeps the match steady over a series of fixes: an approach is only given up for a clearly and repeatedly better one,
 * nothing changes while standing (standing at red is the main use), and the matched position is drawn on the road.
 * Outliers and the heading while standing are the GNSS node's job.
 */
internal class ApproachTracker {
    private var accepted: DevicePosition? = null
    private var heldId: Pair<IntersectionKey, Int>? = null
    private var scores = emptyMap<Pair<IntersectionKey, Int>, Double>()
    private var misses = 0
    private var distanceM: Double? = null
    private var last: DriverFix? = null

    fun clear() {
        accepted = null
        last = null
        release()
    }

    fun update(position: DevicePosition, maps: Collection<MapIntersection>, profile: SremProfile): DriverFix {
        val previous = accepted
        // The caller also re-runs on its clock; the same fix must not count twice.
        last?.let { if (position == previous && it.approach != null) return it }
        val elapsedS = previous?.let { ((position.timeMs - it.timeMs) / 1_000.0).coerceIn(0.0, 3.0) } ?: 0.0
        accepted = position

        val pedestrian = profile == SremProfile.PEDESTRIAN
        val standing = position.speedMetersPerSecond == null
        var held = heldId?.let { id ->
            maps.firstOrNull { it.key == id.first }?.let { map -> approaches(map, profile).firstOrNull { it.id == id } }
        }
        if (held == null) release()
        // Standing GNSS drifts; a held match only changes once the device moves again.
        if (held == null || !standing || pedestrian) {
            val heading = position.headingDeg.takeUnless { pedestrian }
            val candidates = approachCandidates(position, heading, maps, profile)
            held = select(held, candidates, position, maps, pedestrian)
        }
        return fix(position, held, maps, elapsedS, pedestrian).also { last = it }
    }

    private fun select(
        held: Approach?,
        candidates: List<ApproachCandidate>,
        position: DevicePosition,
        maps: Collection<MapIntersection>,
        pedestrian: Boolean,
    ): Approach? {
        val heldCost = held?.let { scores[it.id] }
        scores = candidates.associate { candidate ->
            // A newcomer starts no better than the held approach, so one lucky fix does not win.
            val before = scores[candidate.approach.id] ?: maxOf(candidate.cost, heldCost ?: candidate.cost)
            candidate.approach.id to SCORE_MEMORY * before + (1 - SCORE_MEMORY) * candidate.cost
        }
        val best = candidates.minByOrNull { scores.getValue(it.approach.id) }?.approach
        if (held == null) return best?.also { hold(it) }

        val current = scores[held.id]
        if (current == null) {
            misses++
            if (misses < MISSES_TO_RELEASE && (pedestrian || !leftBehind(held, position, maps))) {
                if (heldCost != null) scores = scores + (held.id to heldCost)
                return held
            }
            release()
            return best?.also { hold(it) }
        }
        misses = 0
        return if (best != null && scores.getValue(best.id) + SWITCH_MARGIN < current) best.also { hold(it) } else held
    }

    private fun leftBehind(approach: Approach, position: DevicePosition, maps: Collection<MapIntersection>): Boolean {
        val map = maps.first { it.key == approach.key }
        val point = map.positionInIntersectionCm(position.latitudeE7, position.longitudeE7)
        return approach.lanes.map { project(point, it.polyline(extend = true)) }
            .minBy { it.lateralCm }.pastStartCm > LEFT_BEHIND_CM
    }

    private fun hold(approach: Approach) {
        if (heldId != approach.id) distanceM = null
        heldId = approach.id
        misses = 0
    }

    private fun release() {
        heldId = null
        scores = emptyMap()
        misses = 0
        distanceM = null
    }

    private fun fix(
        position: DevicePosition,
        approach: Approach?,
        maps: Collection<MapIntersection>,
        elapsedS: Double,
        pedestrian: Boolean,
    ): DriverFix {
        if (approach == null) return DriverFix(position, null)
        val map = maps.first { it.key == approach.key }
        val point = map.positionInIntersectionCm(position.latitudeE7, position.longitudeE7)
        if (pedestrian) {
            val lane = approach.lanes.single()
            val metres = project(point, lane.polyline(extend = false)).lateralCm / 100.0
            return DriverFix(position, DriverApproach(approach.key, approach.laneIds, metres))
        }
        val line = approach.middleLane.polyline(extend = true)
        val projection = project(point, line)
        val distance = smooth((projection.alongCm - projection.pastStartCm) / 100.0, position, elapsedS)
        val (snapped, heading) = pointBeforeStopLine(line, distance * 100.0)
        val (latitude, longitude) = map.latLonOfIntersectionCm(snapped)
        val drawn = position.copy(
            latitudeE7 = (latitude * 10_000_000.0).roundToInt(),
            longitudeE7 = (longitude * 10_000_000.0).roundToInt(),
            heading = (heading * 10).roundToInt(),
            hasHeading = true,
        )
        return DriverFix(drawn, DriverApproach(approach.key, approach.laneIds, distance))
    }

    /** Predicts from the speed and corrects towards the fix; never backwards, and not at all while standing. */
    private fun smooth(measuredM: Double, position: DevicePosition, elapsedS: Double): Double {
        val before = distanceM
        val speed = position.speedMetersPerSecond
        val next = when {
            before == null || measuredM - before > BACKWARDS_TOLERANCE_M -> measuredM
            speed == null -> before
            else -> {
                val predicted = before - speed * elapsedS
                val gain = (5.0 / (5.0 + (position.accuracyM ?: 5f))).coerceIn(0.15, 0.6)
                minOf(before, predicted + gain * (measuredM - predicted))
            }
        }.coerceAtLeast(-MAX_PAST_STOP_LINE_CM / 100.0)
        distanceM = next
        return next
    }
}
