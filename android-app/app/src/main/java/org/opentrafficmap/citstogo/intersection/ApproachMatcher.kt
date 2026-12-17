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
internal data class DriverFix(val position: DevicePosition, val approach: DriverApproach?, val manual: Boolean = false)

/** A lane the user pressed on the map: its arm is matched until the user leaves it. */
internal data class ManualChoice(val intersection: IntersectionKey, val laneId: Int)

private const val CANDIDATE_RADIUS_M = 300.0
private const val UPSTREAM_EXTENSION_CM = 15_000f
private const val MIN_LATERAL_LIMIT_CM = 1_200.0
private const val MAX_LATERAL_LIMIT_CM = 2_500.0
private const val PEDESTRIAN_LATERAL_LIMIT_CM = 1_500.0
/** A crossing counts as walked once the user is this far beyond its far end. */
private const val PASSED_BEYOND_CM = 200.0
/** A vehicle has left the intersection once it is this far along one of the exit lanes it leads into. */
private const val EXIT_BEYOND_CM = 500.0
/** Without a known exit, a vehicle has left the intersection once it is this far outside its outline. */
private const val OUTSIDE_OUTLINE_CM = 1_500.0
/** A pedestrian between the ends of a crossing stays matched to it within this distance of its line. */
private const val PEDESTRIAN_KEEP_LATERAL_CM = 400.0
private val OUTLINE_LANE_TYPES = setOf(LaneType.Vehicle, LaneType.Bike, LaneType.TrackedVehicle)
private val ORIGIN = Float2(0f, 0f)
/** A pressed arm that is still ahead is given up once the user has moved this much farther from it again. */
private const val CHOICE_ABANDONED_CM = 5_000.0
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

/**
 * The approaches that fit a single fix; stateless, see [ApproachTracker] for what keeps the match steady.
 * [finished] is a crossing the user has walked and that must not come back while the heading is unknown.
 */
internal fun approachCandidates(
    position: DevicePosition,
    headingDeg: Float?,
    maps: Collection<MapIntersection>,
    profile: SremProfile,
    finished: Pair<IntersectionKey, Int>? = null,
): List<ApproachCandidate> {
    val pedestrian = profile == SremProfile.PEDESTRIAN
    val accuracyM = maxOf(position.accuracyM?.toDouble() ?: MIN_ACCURACY_M, MIN_ACCURACY_M)
    val lateralLimit = (accuracyM * 150.0).coerceIn(MIN_LATERAL_LIMIT_CM, MAX_LATERAL_LIMIT_CM)
    return maps
        .filter { it.distanceTo(position.latitudeE7, position.longitudeE7) <= CANDIDATE_RADIUS_M }
        .flatMap { map ->
            val point = map.positionInIntersectionCm(position.latitudeE7, position.longitudeE7)
            approaches(map, profile).mapNotNull { approach ->
                if (pedestrian) {
                    return@mapNotNull pedestrianCandidate(approach, point, headingDeg, accuracyM)
                        ?.takeUnless { approach.id == finished && headingDeg == null }
                }
                val nearest = approach.lanes.map { project(point, it.polyline(extend = true)) }
                    .minBy { it.lateralCm }
                if (nearest.lateralCm > lateralLimit) return@mapNotNull null
                var cost = (nearest.lateralCm / (accuracyM * 100.0)).let { it * it }
                if (nearest.pastStartCm > MAX_PAST_STOP_LINE_CM) return@mapNotNull null
                if (headingDeg != null) {
                    val diff = angleDifferenceDeg(headingDeg.toDouble(), nearest.travelHeadingDeg)
                    if (diff > MAX_HEADING_DIFF_DEG) return@mapNotNull null
                    cost += (diff / HEADING_SIGMA_DEG).let { it * it }
                }
                ApproachCandidate(approach, cost, nearest.lateralCm, nearest.alongCm - nearest.pastStartCm)
            }
        }
}

/**
 * A crossing in front of the user: it must run within [MAX_HEADING_DIFF_DEG] of the way they face and not be walked
 * already. Without a heading, the nearest crossing wins, and [ApproachTracker] decides when it is done.
 */
private fun pedestrianCandidate(
    approach: Approach,
    point: Float2,
    headingDeg: Float?,
    accuracyM: Double,
): ApproachCandidate? {
    val polyline = approach.lanes.single().polyline(extend = false)
    val nearest = project(point, polyline)
    if (nearest.lateralCm > PEDESTRIAN_LATERAL_LIMIT_CM + accuracyM * 100.0) return null
    var cost = (nearest.lateralCm / (accuracyM * 100.0)).let { it * it }
    if (headingDeg != null) {
        val direction = walkingDirection(polyline, headingDeg.toDouble()) ?: return null
        val along = alongCrossingCm(polyline, point)
        if (crossedFarEnd(direction.sign, along, crossingLengthCm(polyline))) return null
        cost += (direction.diffDeg / HEADING_SIGMA_DEG).let { it * it }
    }
    return ApproachCandidate(approach, cost, nearest.lateralCm, nearest.alongCm - nearest.pastStartCm)
}

/** Which way along a crossing the user walks: +1 from its first node towards the last, -1 back. */
private data class WalkingDirection(val sign: Int, val diffDeg: Double)

private fun walkingDirection(polyline: List<Float2>, headingDeg: Double): WalkingDirection? {
    val first = polyline.first()
    val last = polyline.last()
    val axis = (Math.toDegrees(atan2((last.x - first.x).toDouble(), (last.y - first.y).toDouble())) + 360.0) % 360.0
    val forward = angleDifferenceDeg(headingDeg, axis)
    val backward = angleDifferenceDeg(headingDeg, axis + 180.0)
    return when {
        forward <= MAX_HEADING_DIFF_DEG && forward <= backward -> WalkingDirection(1, forward)
        backward <= MAX_HEADING_DIFF_DEG -> WalkingDirection(-1, backward)
        else -> null
    }
}

/** Distance from the first node along the crossing, not clamped: negative before it, longer than it past the end. */
private fun alongCrossingCm(polyline: List<Float2>, point: Float2): Double {
    val first = polyline.first()
    val last = polyline.last()
    val length = crossingLengthCm(polyline)
    if (length < 1.0) return 0.0
    return ((point.x - first.x) * (last.x - first.x) + (point.y - first.y) * (last.y - first.y)).toDouble() / length
}

private fun crossingLengthCm(polyline: List<Float2>): Double {
    val first = polyline.first()
    val last = polyline.last()
    return hypot((last.x - first.x).toDouble(), (last.y - first.y).toDouble())
}

/** Whether a user walking in [sign] direction is beyond the far end of the crossing. */
private fun crossedFarEnd(sign: Int, along: Double, length: Double): Boolean {
    val far = if (sign > 0) length else 0.0
    return sign * (along - far) > PASSED_BEYOND_CM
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
    /** Pedestrians without a heading: which half of the held crossing the user started on, -1 or +1. */
    private var startSide: Int? = null
    /** A crossing the user has walked; kept out of the matches while there is no heading. */
    private var finished: Pair<IntersectionKey, Int>? = null
    /** The arm the user pressed, by its approach id, until they leave it or press it again. */
    private var chosen: Pair<IntersectionKey, Int>? = null
    private var choiceRequested = false
    private var requestedChoice: ManualChoice? = null
    /** The vehicle arm the user has driven past the stop line of, and not yet left the intersection by. */
    private var crossing: Pair<IntersectionKey, Int>? = null
    /** The held vehicle arm that was matched before its stop line, so that a crossing of it was really driven. */
    private var approached: Pair<IntersectionKey, Int>? = null
    /** The closest the user has been to the pressed arm since pressing it. */
    private var closestToChosenCm = Double.MAX_VALUE

    fun clear() {
        accepted = null
        last = null
        finished = null
        chosen = null
        choiceRequested = false
        release()
    }

    /** Picks the arm of [choice] by hand, or with null returns to automatic. Takes effect on the next [update]. */
    fun choose(choice: ManualChoice?) {
        requestedChoice = choice
        // Returning to automatic when nothing is pressed must not disturb the match, e.g. on a stray press.
        choiceRequested = choice != null || chosen != null
        // A new choice must count even for the same fix.
        if (choiceRequested) last = null
    }

    fun update(position: DevicePosition, maps: Collection<MapIntersection>, profile: SremProfile): DriverFix {
        val previous = accepted
        // The caller also re-runs on its clock; the same fix must not count twice.
        last?.let { if (position == previous && it.approach != null) return it }
        val elapsedS = previous?.let { ((position.timeMs - it.timeMs) / 1_000.0).coerceIn(0.0, 3.0) } ?: 0.0
        accepted = position

        val pedestrian = profile == SremProfile.PEDESTRIAN
        val standing = position.speedMetersPerSecond == null
        val heading = position.headingDeg
        // A known heading says the user is facing on, so what was walked before is no longer ruled out.
        if (heading != null) finished = null
        if (choiceRequested) applyChoice(maps, profile)
        var held = heldId?.let { id ->
            maps.firstOrNull { it.key == id.first }?.let { map -> approaches(map, profile).firstOrNull { it.id == id } }
        }
        if (held == null) release()
        // A pressed arm holds until the user leaves it; it is not chosen again by the matcher while it is held.
        val manual = chosen?.let { id -> approachById(id, maps, profile) }
        if (chosen != null) {
            if (manual == null || leftChosen(manual, position, maps, heading, pedestrian)) {
                if (pedestrian && manual != null) finished = manual.id
                chosen = null
                release()
                held = null
            } else {
                if (heldId != manual.id) hold(manual)
                held = manual
            }
        }
        if (pedestrian && held != null && chosen == null && passedFarEnd(held, position, maps, heading)) {
            finished = held.id
            release()
            held = null
        }
        if (!pedestrian) held = trackCrossing(held, position, maps)
        val before = heldId
        // A vehicle that has crossed its stop line, and a pedestrian within a crossing, keep their match whatever the heading.
        val keepHeld = held != null && (crossing != null || pedestrian && insideCrosswalk(held, position, maps))
        // Standing GNSS drifts; a held match only changes once the device moves again.
        if (chosen == null && !keepHeld && (held == null || !standing || pedestrian)) {
            val candidates = approachCandidates(position, heading, maps, profile, finished)
            held = select(held, candidates, position, maps, pedestrian, heading)
        }
        if (pedestrian && held != null && (heldId != before || startSide == null)) {
            startSide = sideOfCrossing(held, position, maps)
        }
        return fix(
            position, held, maps, elapsedS, pedestrian,
            manual = chosen != null && held != null,
            crossed = crossing != null,
        ).also { last = it }
    }

    /**
     * Vehicles: an arm is crossed once the position is past its stop line, and stays matched until the user has left
     * the intersection, whatever the heading and whether standing or not. Jitter back before the stop line ends the
     * crossing, and matching goes on as before.
     */
    private fun trackCrossing(held: Approach?, position: DevicePosition, maps: Collection<MapIntersection>): Approach? {
        if (held == null) return null
        val map = maps.firstOrNull { it.key == held.key } ?: return held
        val point = map.positionInIntersectionCm(position.latitudeE7, position.longitudeE7)
        val past = pastStopLine(held, point)
        if (!past) approached = held.id
        if (crossing != held.id) {
            if (past) crossing = held.id
            return held
        }
        if (!past) {
            crossing = null
            return held
        }
        if (leftIntersection(held, map, point, position)) {
            release()
            return null
        }
        return held
    }

    private fun pastStopLine(approach: Approach, point: Float2): Boolean =
        approach.lanes.map { project(point, it.polyline(extend = true)) }.minBy { it.lateralCm }.pastStartCm > 0.0

    /** Vehicles: whether the position is on an exit lane of [approach], or clearly outside the intersection. */
    private fun leftIntersection(approach: Approach, map: MapIntersection, point: Float2, position: DevicePosition): Boolean {
        val accuracyM = maxOf(position.accuracyM?.toDouble() ?: MIN_ACCURACY_M, MIN_ACCURACY_M)
        val lateralLimit = (accuracyM * 150.0).coerceIn(MIN_LATERAL_LIMIT_CM, MAX_LATERAL_LIMIT_CM)
        val onExit = exitLanes(approach, map).any { lane ->
            val polyline = lane.polyline(extend = false)
            // Ordered from the intersection outwards, so that the along distance counts from its inner end.
            val outward = if (polyline.first().distanceTo(ORIGIN) <= polyline.last().distanceTo(ORIGIN)) {
                polyline
            } else {
                polyline.asReversed()
            }
            val projection = project(point, outward)
            projection.lateralCm <= lateralLimit && projection.alongCm >= EXIT_BEYOND_CM
        }
        return onExit || outsideOutline(map, point) > OUTSIDE_OUTLINE_CM
    }

    /** The lanes that the connections of [approach] lead to, when those are in this same intersection. */
    private fun exitLanes(approach: Approach, map: MapIntersection): List<MapLane> {
        val ids = approach.lanes.flatMapTo(mutableSetOf()) { lane ->
            lane.connections.filter { it.remoteIntersection == null }.map { it.laneId }
        }
        return map.lanes.filter { it.id in ids && it.nodes.size >= 2 }
    }

    /** How far [point] lies outside the outline through the first nodes of the intersection's lanes; 0 inside it. */
    private fun outsideOutline(map: MapIntersection, point: Float2): Double {
        val corners = map.lanes
            .filter { it.laneType in OUTLINE_LANE_TYPES && it.nodes.size >= 2 }
            .map { Float2(it.nodes.first().xCm.toFloat(), it.nodes.first().yCm.toFloat()) }
        val hull = convexHull(corners)
        // Too few points to enclose anything: the outline says nothing, so it does not end a crossing.
        if (hull.size < 3) return 0.0
        val inside = hull.indices.all { i -> crossCm(hull[i], hull[(i + 1) % hull.size], point) >= 0.0 }
        return if (inside) 0.0 else distanceToPolyline(point, hull + hull.first())
    }

    /** Pedestrians: between the two ends of [approach] and within a few metres of its line, whichever way they face. */
    private fun insideCrosswalk(approach: Approach, position: DevicePosition, maps: Collection<MapIntersection>): Boolean {
        val map = maps.firstOrNull { it.key == approach.key } ?: return false
        val polyline = approach.lanes.single().polyline(extend = false)
        val point = map.positionInIntersectionCm(position.latitudeE7, position.longitudeE7)
        val along = alongCrossingCm(polyline, point)
        return along in 0.0..crossingLengthCm(polyline) && project(point, polyline).lateralCm <= PEDESTRIAN_KEEP_LATERAL_CM
    }

    /** Applies a request from [choose]: a lane that is no arm's ingress changes nothing. */
    private fun applyChoice(maps: Collection<MapIntersection>, profile: SremProfile) {
        choiceRequested = false
        val request = requestedChoice
        if (request == null) {
            // An arm that is really being crossed stays matched: automatic matching could not find it again.
            val driven = chosen != null && crossing == chosen && approached == chosen
            chosen = null
            if (!driven) release()
            return
        }
        val map = maps.firstOrNull { it.key == request.intersection } ?: return
        val arm = armOfLane(map, profile, request.laneId) ?: return
        chosen = arm.id
        closestToChosenCm = Double.MAX_VALUE
        // Pressing the arm that is already matched keeps what is known about it.
        if (heldId != arm.id) release()
    }

    private fun approachById(id: Pair<IntersectionKey, Int>, maps: Collection<MapIntersection>, profile: SremProfile): Approach? =
        maps.firstOrNull { it.key == id.first }?.let { map -> approaches(map, profile).firstOrNull { it.id == id } }

    /** Whether the user has left the pressed arm: out of range, left the intersection, or past a crossing's far end. */
    private fun leftChosen(
        approach: Approach,
        position: DevicePosition,
        maps: Collection<MapIntersection>,
        headingDeg: Float?,
        pedestrian: Boolean,
    ): Boolean {
        val map = maps.firstOrNull { it.key == approach.key } ?: return true
        if (map.distanceTo(position.latitudeE7, position.longitudeE7) > CANDIDATE_RADIUS_M) return true
        if (pedestrian) return passedFarEnd(approach, position, maps, headingDeg)
        // Before its stop line the pressed arm is simply the one being approached; only the intersection ends it.
        if (crossing != approach.id) return movedAway(approach, map, position)
        val point = map.positionInIntersectionCm(position.latitudeE7, position.longitudeE7)
        return leftIntersection(approach, map, point, position)
    }

    /**
     * Whether the user is moving away from the pressed arm while it is still ahead: [CHOICE_ABANDONED_CM] farther
     * than the closest they have been. Its stop line counts for vehicles, the whole line of a crossing for pedestrians.
     */
    private fun movedAway(approach: Approach, map: MapIntersection, position: DevicePosition): Boolean {
        val point = map.positionInIntersectionCm(position.latitudeE7, position.longitudeE7)
        val distance = if (approach.lanes.first().laneType in OUTLINE_LANE_TYPES) {
            val stopLine = approach.middleLane.nodes[0]
            point.distanceTo(Float2(stopLine.xCm.toFloat(), stopLine.yCm.toFloat()))
        } else {
            distanceToPolyline(point, approach.lanes.single().polyline(extend = false))
        }
        closestToChosenCm = minOf(closestToChosenCm, distance)
        // Standing GNSS drifts, so only a moving user can leave.
        return position.speedMetersPerSecond != null && distance - closestToChosenCm > CHOICE_ABANDONED_CM
    }

    /** Pedestrians: whether the user has walked over [approach] and is beyond its far end. */
    private fun passedFarEnd(
        approach: Approach,
        position: DevicePosition,
        maps: Collection<MapIntersection>,
        headingDeg: Float?,
    ): Boolean {
        val map = maps.firstOrNull { it.key == approach.key } ?: return false
        val polyline = approach.lanes.single().polyline(extend = false)
        val point = map.positionInIntersectionCm(position.latitudeE7, position.longitudeE7)
        val along = alongCrossingCm(polyline, point)
        val length = crossingLengthCm(polyline)
        val direction = headingDeg?.let { walkingDirection(polyline, it.toDouble()) }
        val side = startSide
        return when {
            direction != null -> crossedFarEnd(direction.sign, along, length)
            side != null -> side * (along - length / 2) < -(length / 2 + PASSED_BEYOND_CM)
            else -> false
        }
    }

    /** Which half of [approach] the user is in: -1 before the middle, +1 after it. */
    private fun sideOfCrossing(approach: Approach, position: DevicePosition, maps: Collection<MapIntersection>): Int {
        val map = maps.firstOrNull { it.key == approach.key } ?: return 1
        val polyline = approach.lanes.single().polyline(extend = false)
        val point = map.positionInIntersectionCm(position.latitudeE7, position.longitudeE7)
        return if (alongCrossingCm(polyline, point) - crossingLengthCm(polyline) / 2 < 0) -1 else 1
    }

    private fun select(
        held: Approach?,
        candidates: List<ApproachCandidate>,
        position: DevicePosition,
        maps: Collection<MapIntersection>,
        pedestrian: Boolean,
        headingDeg: Float?,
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
            // A crossing that drops out because the heading turned away is let go at once; without a heading it may
            // only be a glitch, so it is held for a few fixes.
            val keep = if (pedestrian) headingDeg == null else !leftBehind(held, position, maps)
            if (misses < MISSES_TO_RELEASE && keep) {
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
        crossing = null
        approached = null
        scores = emptyMap()
        misses = 0
        distanceM = null
        startSide = null
    }

    private fun fix(
        position: DevicePosition,
        approach: Approach?,
        maps: Collection<MapIntersection>,
        elapsedS: Double,
        pedestrian: Boolean,
        manual: Boolean,
        crossed: Boolean,
    ): DriverFix {
        if (approach == null) return DriverFix(position, null)
        val map = maps.first { it.key == approach.key }
        val point = map.positionInIntersectionCm(position.latitudeE7, position.longitudeE7)
        if (pedestrian) {
            val lane = approach.lanes.single()
            val metres = project(point, lane.polyline(extend = false)).lateralCm / 100.0
            return DriverFix(position, DriverApproach(approach.key, approach.laneIds, metres), manual)
        }
        val line = approach.middleLane.polyline(extend = true)
        val projection = project(point, line)
        if (crossed) {
            // Past the stop line the position is inside the intersection, where the arm's line does not show the way.
            val inside = (projection.alongCm - projection.pastStartCm) / 100.0
            return DriverFix(position, DriverApproach(approach.key, approach.laneIds, inside), manual)
        }
        val distance = smooth((projection.alongCm - projection.pastStartCm) / 100.0, position, elapsedS)
        val (snapped, heading) = pointBeforeStopLine(line, distance * 100.0)
        val (latitude, longitude) = map.latLonOfIntersectionCm(snapped)
        val drawn = position.copy(
            latitudeE7 = (latitude * 10_000_000.0).roundToInt(),
            longitudeE7 = (longitude * 10_000_000.0).roundToInt(),
            heading = (heading * 10).roundToInt(),
            hasHeading = true,
        )
        return DriverFix(drawn, DriverApproach(approach.key, approach.laneIds, distance), manual)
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

/** Twice the signed area of the triangle o, a, b: positive when b lies to the left of the way from o to a. */
private fun crossCm(o: Float2, a: Float2, b: Float2): Double =
    (a.x - o.x).toDouble() * (b.y - o.y) - (a.y - o.y).toDouble() * (b.x - o.x)

/** The convex hull, counter-clockwise (monotone chain). */
private fun convexHull(points: List<Float2>): List<Float2> {
    val sorted = points.distinct().sortedWith(compareBy<Float2>({ it.x }, { it.y }))
    if (sorted.size < 3) return sorted
    fun chain(input: List<Float2>): List<Float2> {
        val hull = ArrayList<Float2>()
        for (p in input) {
            while (hull.size >= 2 && crossCm(hull[hull.size - 2], hull[hull.size - 1], p) <= 0.0) hull.removeAt(hull.size - 1)
            hull.add(p)
        }
        return hull
    }
    return chain(sorted).dropLast(1) + chain(sorted.asReversed()).dropLast(1)
}
