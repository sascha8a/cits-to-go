package org.opentrafficmap.citstogo.livemap

import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.expressions.Expression.all
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.product
import org.maplibre.android.style.expressions.Expression.switchCase
import org.maplibre.android.style.expressions.Expression.toColor
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.intersection.Float2
import org.opentrafficmap.citstogo.intersection.LaneStyle
import org.opentrafficmap.citstogo.intersection.LaneType
import org.opentrafficmap.citstogo.intersection.MapIntersection
import org.opentrafficmap.citstogo.intersection.SceneConnector
import org.opentrafficmap.citstogo.intersection.SpatIntersection
import org.opentrafficmap.citstogo.intersection.connectorAlpha
import org.opentrafficmap.citstogo.intersection.cubicBezierPolyline
import org.opentrafficmap.citstogo.intersection.intersectionScene
import org.opentrafficmap.citstogo.intersection.latLonOfIntersectionCm
import org.opentrafficmap.citstogo.intersection.phaseColorResId
import org.opentrafficmap.citstogo.intersection.renderOrder
import org.opentrafficmap.citstogo.intersection.roadConnectionControlPoints
import org.opentrafficmap.citstogo.intersection.style

/** One intersection of the Driver View map. [spat] is null when there is none that is current. */
internal data class DriverIntersection(
    val map: MapIntersection,
    val spat: SpatIntersection?,
    val visibleLaneIds: Set<Int>,
    /** The lanes of the matched approach. */
    val highlightedLaneIds: Set<Int> = emptySet(),
)

/** The intersections as GeoJSON, drawn from the same scene and lane styles as the Intersection View. */
/**
 * The lane style on the Driver View map. The tram lane is bolder here than in the Intersection View, where it was
 * easy to miss while driving; the other lanes are the shared style.
 */
private fun driverStyle(type: LaneType): LaneStyle =
    if (type == LaneType.TrackedVehicle) {
        type.style().copy(
            widthDp = 10f, backingWidthDp = 14f, backingAlpha = 0.8f, centerGapDp = 3.5f, unsignalizedAlpha = 1f,
        )
    } else {
        type.style()
    }

internal object DriverMapFeatures {
    const val KIND = "kind"
    const val LANE = "lane"
    const val CONNECTOR = "connector"
    const val TYPE = "laneType"
    const val COLOR = "color"
    const val ALPHA = "alpha"
    const val BACKING_COLOR = "backingColor"
    const val BACKING_FACTOR = "backingFactor"
    const val GAP_COLOR = "gapColor"
    const val HIGHLIGHT_COLOR = "highlightColor"
    const val MATCHED = "matched"
    /** The lane a feature belongs to; for a connector, its ingress lane. */
    const val LANE_ID = "laneId"
    /** [org.opentrafficmap.citstogo.intersection.IntersectionKey.toString] of the intersection. */
    const val INTERSECTION = "intersection"

    private const val MAX_CONTROL_DISTANCE_CM = 1_500f

    /** @param colorOf resolves a colour resource, so that the map follows the theme like the canvas does. */
    fun build(intersections: List<DriverIntersection>, colorOf: (Int) -> Int): FeatureCollection {
        fun hex(resId: Int) = "#" + (colorOf(resId) and 0xFFFFFF).toString(16).padStart(6, '0')
        val features = ArrayList<Feature>()
        for (intersection in intersections) {
            val map = intersection.map
            val highlighted = intersection.highlightedLaneIds
            fun add(
                kind: String,
                type: LaneType,
                laneId: Int,
                points: List<Float2>,
                color: String,
                alpha: Float,
                matched: Boolean,
            ) {
                val coordinates = points.map { point ->
                    val (lat, lon) = map.latLonOfIntersectionCm(point)
                    Point.fromLngLat(lon, lat)
                }
                features += Feature.fromGeometry(LineString.fromLngLats(coordinates)).apply {
                    addStringProperty(KIND, kind)
                    addStringProperty(TYPE, type.name)
                    addStringProperty(COLOR, color)
                    addNumberProperty(ALPHA, alpha)
                    addStringProperty(BACKING_COLOR, hex(R.color.lane_backing))
                    addNumberProperty(BACKING_FACTOR, if (kind == CONNECTOR) alpha else 1f)
                    addStringProperty(GAP_COLOR, hex(R.color.surface))
                    addStringProperty(HIGHLIGHT_COLOR, hex(R.color.primary))
                    addBooleanProperty(MATCHED, matched)
                    addNumberProperty(LANE_ID, laneId)
                    addStringProperty(INTERSECTION, map.key.toString())
                }
            }

            val scene = intersectionScene(map, intersection.visibleLaneIds)
            for (lane in scene.lanes) {
                val style = driverStyle(lane.laneType)
                add(
                    LANE, lane.laneType, lane.id, lane.nodes.map { Float2(it.xCm.toFloat(), it.yCm.toFloat()) },
                    hex(style.colorRes), style.unsignalizedAlpha, lane.id in highlighted,
                )
            }
            for (connector in scene.connectors) {
                val phase = connector.phase(intersection.spat)
                add(
                    CONNECTOR, connector.lane.laneType, connector.lane.id, connector.curve(),
                    hex(phase?.phaseColorResId() ?: connector.lane.laneType.style().colorRes),
                    if (connector.tram) 1f else connectorAlpha(connector.signalized(intersection.spat), connector.tram),
                    connector.lane.id in highlighted || connector.target.id in highlighted,
                )
            }
        }
        return FeatureCollection.fromFeatures(features)
    }

    private fun SceneConnector.curve(): List<Float2> {
        val controls = roadConnectionControlPoints(
            shape.start.x, shape.start.y, shape.startAdjacent.x, shape.startAdjacent.y,
            shape.end.x, shape.end.y, shape.endAdjacent.x, shape.endAdjacent.y,
            MAX_CONTROL_DISTANCE_CM,
        )
        return cubicBezierPolyline(
            shape.start, Float2(controls.startX, controls.startY), Float2(controls.endX, controls.endY), shape.end,
        )
    }
}

internal object DriverMapLayers {
    private const val SOURCE = "driver-intersections"
    private const val HIGHLIGHT = "driver-highlight"
    private const val OWN_POSITION_LAYER_PREFIX = "mapbox-location-"

    /** The lane and connector layers, the ones a tap on the map can hit. */
    private val tappable = LinkedHashSet<String>()

    fun tappableLayerIds(): Array<String> = tappable.toTypedArray()

    /** Adds, bottom to top: the matched approach, then all lanes and all connectors, each ordered by lane type. */
    fun addTo(style: Style) {
        if (style.getSource(SOURCE) != null) return
        style.addSource(GeoJsonSource(SOURCE))
        val ownPosition = style.layers.firstOrNull { it.id.startsWith(OWN_POSITION_LAYER_PREFIX) }?.id
        tappable.clear()
        fun add(layer: LineLayer) {
            layer.setProperties(lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND))
            if (ownPosition != null) style.addLayerBelow(layer, ownPosition) else style.addLayer(layer)
            if (layer.id != HIGHLIGHT) tappable += layer.id
        }

        add(
            LineLayer(HIGHLIGHT, SOURCE)
                .withProperties(
                    lineColor(colorOf(DriverMapFeatures.HIGHLIGHT_COLOR)),
                    lineWidth(
                        switchCase(
                            eq(get(DriverMapFeatures.TYPE), literal(LaneType.TrackedVehicle.name)),
                            literal(22f),
                            literal(15f),
                        ),
                    ),
                    lineOpacity(0.5f),
                )
                .withFilter(eq(get(DriverMapFeatures.MATCHED), true)),
        )
        for (kind in listOf(DriverMapFeatures.LANE, DriverMapFeatures.CONNECTOR)) {
            for (type in LaneType.entries.sortedBy { it.renderOrder() }) {
                val lane = driverStyle(type)
                val filter = all(
                    eq(get(DriverMapFeatures.KIND), literal(kind)),
                    eq(get(DriverMapFeatures.TYPE), literal(type.name)),
                )
                fun line(part: String, widthDp: Float, color: String, opacity: Expression) {
                    val layer = LineLayer("driver-$kind-${type.name}-$part", SOURCE)
                        .withProperties(lineColor(colorOf(color)), lineWidth(widthDp), lineOpacity(opacity))
                        .withFilter(filter)
                    // MapLibre measures dashes in line widths.
                    lane.dashDp?.let { dash -> layer.setProperties(lineDasharray(Array(dash.size) { dash[it] / widthDp })) }
                    add(layer)
                }
                lane.backingWidthDp?.let {
                    line(
                        "backing", it, DriverMapFeatures.BACKING_COLOR,
                        product(literal(lane.backingAlpha), get(DriverMapFeatures.BACKING_FACTOR)),
                    )
                }
                line("line", lane.widthDp, DriverMapFeatures.COLOR, get(DriverMapFeatures.ALPHA))
                lane.centerGapDp?.let { line("gap", it, DriverMapFeatures.GAP_COLOR, literal(1f)) }
            }
        }
    }

    private fun colorOf(property: String) = toColor(get(property))

    fun update(style: Style, features: FeatureCollection) {
        if (!style.isFullyLoaded) return
        style.getSourceAs<GeoJsonSource>(SOURCE)?.setGeoJson(features)
    }
}
