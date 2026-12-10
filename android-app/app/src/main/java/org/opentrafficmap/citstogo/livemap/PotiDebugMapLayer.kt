package org.opentrafficmap.citstogo.livemap

import com.google.gson.JsonObject
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.expressions.Expression.color
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.neq
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import org.opentrafficmap.citstogo.gnss.Confidence
import org.opentrafficmap.citstogo.gnss.DebugGeometry
import org.opentrafficmap.citstogo.gnss.DebugPose
import org.opentrafficmap.citstogo.gnss.DebugPoseId
import org.opentrafficmap.citstogo.gnss.GeoPoint
import org.opentrafficmap.citstogo.gnss.PotiDebug
import kotlin.math.max
import kotlin.math.min

/**
 * Draws the positions of the PoTi node on the map while the debug menu is on. Dots: a small one for every pose of the
 * recent trail, a large one for the latest of each kind. Around the latest poses: a ring at the 95 % accuracy the app
 * would report, a wedge for the heading with its 95 % width, and for the filtered pose a dashed ellipse of the filter's
 * own 95 % covariance. Orange is a raw fix, grey a network fix, red a rejected fix and blue the filtered position.
 */
internal object PotiDebugMapLayer {
    private const val SOURCE = "poti-debug"
    private const val AREAS = "poti-debug-areas"
    private const val TRAIL = "poti-debug-trail"
    private const val LATEST = "poti-debug-latest"
    private const val FILL = "poti-debug-fill"
    private const val OUTLINE = "poti-debug-outline"
    private const val ELLIPSE = "poti-debug-ellipse"
    private const val POSE = "pose"
    private const val KIND = "kind"
    private const val KIND_ELLIPSE = "ellipse"
    private const val KIND_ACCURACY = "accuracy"
    private const val KIND_HEADING = "heading"
    private const val IS_LATEST = "latest"
    private const val OWN_POSITION_LAYER_PREFIX = "mapbox-location-"
    private const val RAW = 0xFFFF9800.toInt()
    private const val NETWORK = 0xFF9E9E9E.toInt()
    private const val REJECTED = 0xFFE53935.toInt()
    private const val FILTERED = 0xFF1E88E5.toInt()
    private const val ELLIPSE_COLOUR = 0xFF0D47A1.toInt()
    private const val MIN_WEDGE_LENGTH_M = 10.0
    private const val MIN_WEDGE_HALF_WIDTH_DEG = 2.0
    private const val MAX_WEDGE_HALF_WIDTH_DEG = 90.0
    private const val UNKNOWN_WEDGE_HALF_WIDTH_DEG = 15.0

    /** Adds the layers on first use and replaces their data; null empties them. */
    fun update(style: Style, debug: PotiDebug?) {
        if (!style.isFullyLoaded) return
        if (style.getSource(SOURCE) == null) add(style)
        style.getSourceAs<GeoJsonSource>(SOURCE)?.setGeoJson(points(debug))
        style.getSourceAs<GeoJsonSource>(AREAS)?.setGeoJson(areas(debug))
    }

    fun points(debug: PotiDebug?): FeatureCollection {
        if (debug == null) return FeatureCollection.fromFeatures(emptyList())
        return FeatureCollection.fromFeatures(
            debug.trail.map { point(it, latest = false) } + debug.poses.map { point(it, latest = true) },
        )
    }

    fun areas(debug: PotiDebug?): FeatureCollection =
        FeatureCollection.fromFeatures(debug?.poses.orEmpty().flatMap(::areasOf))

    private fun point(pose: DebugPose, latest: Boolean) = Feature.fromGeometry(
        Point.fromLngLat(pose.longitude, pose.latitude),
        JsonObject().apply {
            addProperty(POSE, pose.id.name)
            addProperty(IS_LATEST, latest)
        },
    )

    private fun areasOf(pose: DebugPose): List<Feature> {
        val center = GeoPoint(pose.latitude, pose.longitude)
        val radius95 = pose.sigmaM?.let(Confidence::radius95)
        return listOfNotNull(
            radius95?.let { polygon(pose, KIND_ACCURACY, DebugGeometry.circle(center, it)) },
            pose.covariance?.let { polygon(pose, KIND_ELLIPSE, DebugGeometry.errorEllipse(center, it)) },
            pose.headingDeg?.let { heading ->
                val halfWidth = pose.headingSigmaDeg?.let { Confidence.value95(it) } ?: UNKNOWN_WEDGE_HALF_WIDTH_DEG
                polygon(
                    pose,
                    KIND_HEADING,
                    DebugGeometry.wedge(
                        center,
                        heading,
                        halfWidth.coerceIn(MIN_WEDGE_HALF_WIDTH_DEG, MAX_WEDGE_HALF_WIDTH_DEG),
                        max(MIN_WEDGE_LENGTH_M, 1.5 * (radius95 ?: 0.0)).let { min(it, MAX_WEDGE_LENGTH_M) },
                    ),
                )
            },
        )
    }

    private fun polygon(pose: DebugPose, kind: String, ring: List<GeoPoint>) = Feature.fromGeometry(
        Polygon.fromLngLats(listOf(ring.map { Point.fromLngLat(it.longitude, it.latitude) })),
        JsonObject().apply {
            addProperty(POSE, pose.id.name)
            addProperty(KIND, kind)
        },
    )

    private fun add(style: Style) {
        style.addSource(GeoJsonSource(SOURCE))
        style.addSource(GeoJsonSource(AREAS))
        val colour: Expression = Expression.match(
            get(POSE),
            literal(DebugPoseId.RawFix.name), color(RAW),
            literal(DebugPoseId.NetworkFix.name), color(NETWORK),
            literal(DebugPoseId.Rejected.name), color(REJECTED),
            literal(DebugPoseId.Filtered.name), color(FILTERED),
            color(NETWORK),
        )
        val notEllipse = neq(get(KIND), literal(KIND_ELLIPSE))
        val fill = FillLayer(FILL, AREAS).withProperties(fillColor(colour), fillOpacity(0.12f)).also { it.setFilter(notEllipse) }
        val outline = LineLayer(OUTLINE, AREAS).withProperties(lineColor(colour), lineWidth(1.5f), lineOpacity(0.8f))
            .also { it.setFilter(notEllipse) }
        val ellipse = LineLayer(ELLIPSE, AREAS)
            .withProperties(lineColor(ELLIPSE_COLOUR), lineWidth(2.5f), lineDasharray(arrayOf(2f, 2f)))
            .also { it.setFilter(eq(get(KIND), literal(KIND_ELLIPSE))) }
        val trail = CircleLayer(TRAIL, SOURCE).withProperties(circleColor(colour), circleRadius(3f), circleOpacity(0.5f))
            .also { it.setFilter(eq(get(IS_LATEST), false)) }
        val latest = CircleLayer(LATEST, SOURCE).withProperties(
            circleColor(colour), circleRadius(7f), circleStrokeColor(0xFFFFFFFF.toInt()), circleStrokeWidth(2f),
        ).also { it.setFilter(eq(get(IS_LATEST), true)) }
        val ownPosition = style.layers.firstOrNull { it.id.startsWith(OWN_POSITION_LAYER_PREFIX) }?.id
        listOf<Layer>(fill, outline, ellipse, trail, latest).forEach { layer ->
            if (ownPosition != null) style.addLayerBelow(layer, ownPosition) else style.addLayer(layer)
        }
    }

    private const val MAX_WEDGE_LENGTH_M = 150.0
}
