package org.opentrafficmap.citstogo.livemap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.roundToInt
import org.maplibre.android.maps.Style

/** Live map marker bitmaps, drawn at runtime for the screen density. */
object MapIcons {
    const val STALE_SUFFIX = "-stale"
    const val POINTER_SUFFIX = "-pointer"
    const val TRAILER_SUFFIX = "-trailer"
    const val OWN_TRAILER = "own-trailer"

    // The DENM colours of OpenTrafficMap, which the event zones and traces share.
    const val DENM_WARNING = 0xFFFF922B.toInt()
    const val DENM_ALERT = 0xFFFF6B6B.toInt()
    const val DENM_OUTLINE = 0xFFFFF4E6.toInt()

    private const val STATION_SIZE_DP = 26f
    private const val POINTER_SIZE_DP = 42f
    // The pointer with a trailer behind the circle, centred on the circle like the pointer alone.
    private const val TRAILER_POINTER_HEIGHT_DP = 62f
    // The own vehicle icon is a 48 dp drawable that the map scales down; its trailer is drawn at the same scale.
    private const val OWN_ICON_SIZE_DP = 48f
    private const val OWN_TRAILER_WIDTH_DP = 28f
    private const val OWN_TRAILER_HEIGHT_DP = 104f
    private const val DENM_SIZE_DP = 30f
    private const val ROAD_SIDE_UNIT_SIZE_DP = 26f
    private const val PIN_SIZE_DP = 38f
    private const val OUTLINE = 0xFFFFFFFF.toInt()
    private const val INK = 0xFF111827.toInt()
    private const val STALE = 0xFF94A3B8.toInt()
    private const val SLATE = 0xFF334155.toInt()
    private const val SIGNAL_RED = 0xFFEF4444.toInt()
    private const val SIGNAL_AMBER = 0xFFF59E0B.toInt()
    private const val SIGNAL_GREEN = 0xFF22C55E.toInt()
    private const val PIN_RED = 0xFFE11D48.toInt()
    // The colours of the vehicle profile icons in res/drawable.
    private const val OWN_ICON_BACKGROUND = 0xFF1A2540.toInt()
    private const val OWN_ICON_INK = 0xFF2DD4BF.toInt()

    /** Adds every icon to [style]. A new style starts without them, so this runs after each style change. */
    fun addTo(style: Style, context: Context) {
        val metrics = context.resources.displayMetrics
        val painter = Painter(metrics.density, metrics.densityDpi)
        StationIconGroup.entries.forEach { group ->
            style.addImage(group.icon, painter.station(group, color(group)))
            style.addImage(group.icon + STALE_SUFFIX, painter.station(group, STALE))
            for (trailer in listOf(false, true)) {
                val pointer = group.icon + POINTER_SUFFIX + if (trailer) TRAILER_SUFFIX else ""
                style.addImage(pointer, painter.pointer(color(group), trailer))
                style.addImage(pointer + STALE_SUFFIX, painter.pointer(STALE, trailer))
            }
        }
        DenmIconGroup.entries.forEach { style.addImage(it.icon, painter.denm(it)) }
        style.addImage(RoadSideUnitHistory.TRAFFIC_LIGHT_ICON, painter.trafficLight())
        style.addImage(RoadSideUnitHistory.ROAD_SIDE_UNIT_ICON, painter.roadSideUnit())
        style.addImage(FocusMarker.ICON, painter.pin())
        style.addImage(OWN_TRAILER, painter.ownTrailer())
    }

    // Not the blue of the own position.
    private fun color(group: StationIconGroup): Int = when (group) {
        StationIconGroup.Car -> 0xFF7C3AED
        StationIconGroup.TruckOrBus -> 0xFFB45309
        StationIconGroup.Tram -> 0xFF0F766E
        StationIconGroup.VulnerableRoadUser -> 0xFF16A34A
        StationIconGroup.SpecialVehicle -> 0xFFEA580C
        StationIconGroup.RoadSideUnit -> 0xFF334155
        StationIconGroup.Unknown -> 0xFFDB2777
    }.toInt()

    /** [dp] is pixels per dp; not named `density`, which would resolve to [Canvas.getDensity] inside the draw blocks. */
    private class Painter(private val dp: Float, private val densityDpi: Int) {
        private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 3f * dp
            color = OUTLINE
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        /** A circle in [color] with the white pictogram of [group]. */
        fun station(group: StationIconGroup, color: Int): Bitmap = draw(STATION_SIZE_DP) { size ->
            val radius = size / 2f - outline.strokeWidth / 2f
            drawCircle(size / 2f, size / 2f, radius, outline)
            fill.color = color
            drawCircle(size / 2f, size / 2f, radius, fill)
            stationPictogram(group, size, color)
        }

        /**
         * A pointer on the edge of a station circle, pointing north; the layer turns it to the heading. The bitmap is
         * larger than the circle and centred on the same point, so the pointer sits just outside it. With [trailer]
         * the bitmap is taller, and a trailer follows behind the circle, opposite the pointer.
         */
        fun pointer(color: Int, trailer: Boolean): Bitmap {
            val heightDp = if (trailer) TRAILER_POINTER_HEIGHT_DP else POINTER_SIZE_DP
            return draw(POINTER_SIZE_DP, heightDp) { width, height ->
                val centerY = height / 2f
                val tip = polygon(width, 0.5f, 0.075f, 0.61f, 0.25f, 0.39f, 0.25f)
                tip.offset(0f, centerY - width / 2f)
                outline.strokeJoin = Paint.Join.MITER
                drawPath(tip, outline)
                outline.strokeJoin = Paint.Join.ROUND
                fill.color = color
                drawPath(tip, fill)
                if (trailer) stationTrailer(width / 2f, centerY, color)
                // Nothing under the circle, so that a translucent stale circle does not show the base of the pointer.
                val clear = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
                drawCircle(width / 2f, centerY, STATION_SIZE_DP / 2f * dp, clear)
            }
        }

        /** A small trailer in [color] on a short drawbar, behind the circle around the centre. */
        private fun Canvas.stationTrailer(centerX: Float, centerY: Float, color: Int) {
            // In dp from the centre, behind the circle of 13 dp radius.
            fun rect(left: Float, top: Float, right: Float, bottom: Float) = RectF(
                centerX + left * dp,
                centerY + top * dp,
                centerX + right * dp,
                centerY + bottom * dp,
            )
            val drawbar = rect(-1.25f, 10f, 1.25f, 19f)
            val box = rect(-7f, 18.5f, 7f, 28f)
            val corner = 2.5f * dp
            drawRect(drawbar, outline)
            drawRoundRect(box, corner, corner, outline)
            fill.color = color
            drawRect(drawbar, fill)
            drawRoundRect(box, corner, corner, fill)
        }

        /**
         * The trailer of the own vehicle in the colours of the vehicle profile icons, south of the icon until the
         * layer turns it to the heading. It is drawn for the unscaled 48 dp icon and centred on it, so that the layer
         * can scale it like MapLibre scales the icon.
         */
        fun ownTrailer(): Bitmap = draw(OWN_TRAILER_WIDTH_DP, OWN_TRAILER_HEIGHT_DP) { width, height ->
            val centerX = width / 2f
            val centerY = height / 2f
            // The pictogram stroke of the icons: 3.2 of 68 viewport units.
            val stroke = 3.2f / 68f * OWN_ICON_SIZE_DP * dp
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeWidth = stroke
                color = OWN_ICON_INK
            }
            // From inside the icon, which covers it, to the box.
            val iconEdge = OWN_ICON_SIZE_DP / 2f * dp
            drawLine(centerX, centerY + iconEdge - 4f * dp, centerX, centerY + iconEdge + 9f * dp, ink)
            val box = RectF(
                centerX - 12f * dp + stroke / 2f,
                centerY + iconEdge + 8f * dp + stroke / 2f,
                centerX + 12f * dp - stroke / 2f,
                centerY + iconEdge + 26f * dp - stroke / 2f,
            )
            val corner = 4f * dp
            fill.color = OWN_ICON_BACKGROUND
            drawRoundRect(box, corner, corner, fill)
            drawRoundRect(box, corner, corner, ink)
        }

        private fun Canvas.stationPictogram(group: StationIconGroup, size: Float, background: Int) {
            fun rect(left: Float, top: Float, right: Float, bottom: Float) =
                RectF(left * size, top * size, right * size, bottom * size)
            val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = OUTLINE }
            val cut = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = background }
            val line = Paint(white).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = 0.075f * size
            }
            val corner = 0.05f * size
            fun line(vararg points: Float) {
                val path = Path().apply {
                    moveTo(points[0] * size, points[1] * size)
                    for (i in 2 until points.size step 2) lineTo(points[i] * size, points[i + 1] * size)
                }
                drawPath(path, line)
            }
            when (group) {
                StationIconGroup.Car -> {
                    drawPath(polygon(size, 0.33f, 0.48f, 0.4f, 0.34f, 0.6f, 0.34f, 0.67f, 0.48f), white)
                    drawRoundRect(rect(0.22f, 0.46f, 0.78f, 0.63f), corner, corner, white)
                    for (x in listOf(0.35f, 0.65f)) {
                        drawCircle(x * size, 0.64f * size, 0.085f * size, cut)
                        drawCircle(x * size, 0.64f * size, 0.055f * size, white)
                    }
                }
                StationIconGroup.TruckOrBus -> {
                    drawRoundRect(rect(0.3f, 0.25f, 0.7f, 0.7f), corner, corner, white)
                    drawRoundRect(rect(0.35f, 0.31f, 0.65f, 0.48f), corner / 2f, corner / 2f, cut)
                    drawCircle(0.38f * size, 0.6f * size, 0.04f * size, cut)
                    drawCircle(0.62f * size, 0.6f * size, 0.04f * size, cut)
                    drawRect(rect(0.33f, 0.7f, 0.41f, 0.76f), white)
                    drawRect(rect(0.59f, 0.7f, 0.67f, 0.76f), white)
                }
                StationIconGroup.Tram -> {
                    line(0.4f, 0.26f, 0.5f, 0.19f, 0.6f, 0.26f)
                    line(0.5f, 0.24f, 0.5f, 0.32f)
                    drawRoundRect(rect(0.31f, 0.32f, 0.69f, 0.72f), corner * 2f, corner * 2f, white)
                    drawRoundRect(rect(0.36f, 0.38f, 0.64f, 0.52f), corner / 2f, corner / 2f, cut)
                    drawCircle(0.5f * size, 0.63f * size, 0.045f * size, cut)
                }
                StationIconGroup.VulnerableRoadUser -> {
                    drawCircle(0.5f * size, 0.26f * size, 0.08f * size, white)
                    line(0.5f, 0.4f, 0.5f, 0.55f)
                    line(0.36f, 0.5f, 0.5f, 0.4f, 0.64f, 0.5f)
                    line(0.4f, 0.74f, 0.5f, 0.55f, 0.6f, 0.74f)
                }
                StationIconGroup.SpecialVehicle -> {
                    drawArc(rect(0.34f, 0.38f, 0.66f, 0.7f), 180f, 180f, true, white)
                    drawRoundRect(rect(0.28f, 0.56f, 0.72f, 0.68f), corner / 2f, corner / 2f, white)
                    line(0.5f, 0.2f, 0.5f, 0.28f)
                    line(0.27f, 0.3f, 0.33f, 0.36f)
                    line(0.73f, 0.3f, 0.67f, 0.36f)
                }
                StationIconGroup.RoadSideUnit -> {
                    val top = 0.42f
                    line(0.5f, top, 0.5f, 0.74f)
                    line(0.38f, 0.74f, 0.62f, 0.74f)
                    val centerX = 0.5f * size
                    val centerY = top * size
                    for (radius in listOf(0.12f * size, 0.22f * size)) {
                        val waves = RectF(centerX - radius, centerY - radius, centerX + radius, centerY + radius)
                        drawArc(waves, -45f, 90f, false, line)
                        drawArc(waves, 135f, 90f, false, line)
                    }
                }
                StationIconGroup.Unknown -> {
                    val text = Paint(white).apply {
                        textAlign = Paint.Align.CENTER
                        textSize = 0.56f * size
                        isFakeBoldText = true
                    }
                    drawText("?", 0.5f * size, 0.5f * size - (text.ascent() + text.descent()) / 2f, text)
                }
            }
        }

        /** A map pin whose tip marks the position; the layer anchors it at its bottom. */
        fun pin(): Bitmap = draw(PIN_SIZE_DP) { size ->
            val head = RectF(0.2f * size, 0.06f * size, 0.8f * size, 0.66f * size)
            val path = Path().apply {
                moveTo(0.5f * size, 0.95f * size)
                cubicTo(0.36f * size, 0.76f * size, 0.2f * size, 0.6f * size, 0.2f * size, 0.36f * size)
                arcTo(head, 180f, 180f)
                cubicTo(0.8f * size, 0.6f * size, 0.64f * size, 0.76f * size, 0.5f * size, 0.95f * size)
                close()
            }
            drawPath(path, outline)
            fill.color = PIN_RED
            drawPath(path, fill)
            fill.color = OUTLINE
            drawCircle(0.5f * size, 0.36f * size, 0.11f * size, fill)
        }

        /** A traffic light head: a dark housing with red, amber and green lamps. */
        fun trafficLight(): Bitmap = draw(ROAD_SIDE_UNIT_SIZE_DP) { size ->
            val housing = RectF(0.27f * size, 0.06f * size, 0.73f * size, 0.94f * size)
            val corner = 0.14f * size
            drawRoundRect(housing, corner, corner, outline)
            fill.color = INK
            drawRoundRect(housing, corner, corner, fill)
            listOf(SIGNAL_RED to 0.24f, SIGNAL_AMBER to 0.5f, SIGNAL_GREEN to 0.76f).forEach { (color, y) ->
                fill.color = color
                drawCircle(0.5f * size, y * size, 0.1f * size, fill)
            }
        }

        /** A rounded square with a mast sending radio waves to both sides. */
        fun roadSideUnit(): Bitmap = draw(ROAD_SIDE_UNIT_SIZE_DP) { size ->
            val square = RectF(0.08f * size, 0.08f * size, 0.92f * size, 0.92f * size)
            val corner = 0.18f * size
            drawRoundRect(square, corner, corner, outline)
            fill.color = SLATE
            drawRoundRect(square, corner, corner, fill)
            val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeWidth = 0.07f * size
                color = OUTLINE
            }
            val top = 0.38f * size
            drawLine(0.5f * size, top, 0.5f * size, 0.78f * size, line)
            drawLine(0.38f * size, 0.78f * size, 0.62f * size, 0.78f * size, line)
            for (radius in listOf(0.13f * size, 0.24f * size)) {
                val waves = RectF(0.5f * size - radius, top - radius, 0.5f * size + radius, top + radius)
                drawArc(waves, -45f, 90f, false, line)
                drawArc(waves, 135f, 90f, false, line)
            }
        }

        /** A circle in the colour of [group] with its abbreviation, like the DENM markers of OpenTrafficMap. */
        fun denm(group: DenmIconGroup): Bitmap = draw(DENM_SIZE_DP) { size ->
            val ring = Paint(outline).apply {
                strokeWidth = 2f * dp
                color = DENM_OUTLINE
            }
            val radius = size / 2f - ring.strokeWidth / 2f
            fill.color = if (group.alert) DENM_ALERT else DENM_WARNING
            drawCircle(size / 2f, size / 2f, radius, fill)
            drawCircle(size / 2f, size / 2f, radius, ring)
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = OUTLINE
                textAlign = Paint.Align.CENTER
                textSize = 14f * dp
                typeface = Typeface.DEFAULT_BOLD
            }
            drawText(group.abbreviation, size / 2f, size / 2f - (text.ascent() + text.descent()) / 2f, text)
        }

        private fun draw(sizeDp: Float, block: Canvas.(size: Float) -> Unit): Bitmap =
            draw(sizeDp, sizeDp) { size, _ -> this.block(size) }

        private fun draw(widthDp: Float, heightDp: Float, block: Canvas.(width: Float, height: Float) -> Unit): Bitmap {
            val width = (widthDp * dp).roundToInt()
            val height = (heightDp * dp).roundToInt()
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            // MapLibre takes the pixel ratio of an image from its density.
            bitmap.density = densityDpi
            Canvas(bitmap).block(width.toFloat(), height.toFloat())
            return bitmap
        }

        /** A closed path through points given as fractions of [size], x before y. */
        private fun polygon(size: Float, vararg points: Float): Path = Path().apply {
            moveTo(points[0] * size, points[1] * size)
            for (i in 2 until points.size step 2) lineTo(points[i] * size, points[i + 1] * size)
            close()
        }
    }
}
