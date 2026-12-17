package dev.mifitrea.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mifitrea.R
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId

/**
 * Recorded route drawn without a map, north up. Segments are never joined to each other.
 * Start is a ring and end is a square.
 *
 * @param zoneId zone or offset recorded with the session, used for the clock times.
 */
@Composable
fun RouteTrace(
    segments: List<ChartRouteSegment>,
    zoneId: ZoneId,
    modifier: Modifier = Modifier,
    chartHeight: Dp = 220.dp,
    sessionRange: ChartTimeRange? = null,
) {
    val route = remember(segments) { cleanRoute(segments) }
    val pointCount = route.sumOf { it.points.size }
    if (pointCount == 0) {
        Text(
            text = stringResource(R.string.chart_route_empty),
            style = MaterialTheme.typography.bodyMedium,
            modifier = modifier,
        )
        return
    }

    val times = route.flatMap { segment -> segment.points.mapNotNull { it.timeMillis } } +
        listOfNotNull(sessionRange?.startMillis, sessionRange?.endMillis)
    val style = if (times.isEmpty()) {
        ClockStyle()
    } else {
        clockStyle(zoneId, Instant.ofEpochMilli(times.min()), Instant.ofEpochMilli(times.max()))
    }
    val clock = rememberClockFormat(zoneId, style)
    val locale = chartLocale()
    val unknownTime = stringResource(R.string.chart_time_unknown)
    fun timeText(time: Long?): String = time?.let(clock) ?: unknownTime

    val first = route.first().points.first()
    val last = route.last().points.last()
    val summary = if (pointCount == 1) {
        stringResource(R.string.chart_route_single, timeText(first.timeMillis))
    } else {
        stringResource(
            R.string.chart_route_summary,
            pluralStringResource(R.plurals.chart_segments, route.size, route.size),
            pluralStringResource(R.plurals.chart_points, pointCount, pointCount),
            timeText(first.timeMillis),
            timeText(last.timeMillis),
        )
    }
    val details = route.mapIndexed { index, segment ->
        val count = segment.points.size
        stringResource(
            R.string.chart_route_segment,
            index + 1,
            timeText(segment.points.first().timeMillis),
            timeText(segment.points.last().timeMillis),
            pluralStringResource(R.plurals.chart_points, count, count),
        )
    }

    val metersTemplate = stringResource(R.string.chart_distance_meters)
    val kilometersTemplate = stringResource(R.string.chart_distance_kilometers)
    fun distanceText(meters: Int): String {
        val number = NumberFormat.getIntegerInstance(locale)
        return if (meters < 1000) {
            metersTemplate.format(locale, number.format(meters))
        } else {
            kilometersTemplate.format(locale, number.format(meters / 1000))
        }
    }

    val routeColor = MaterialTheme.colorScheme.primary
    val endColor = MaterialTheme.colorScheme.tertiary
    val inkColor = MaterialTheme.colorScheme.onSurfaceVariant
    val labelStyle: TextStyle = MaterialTheme.typography.labelSmall.copy(color = inkColor)
    val textMeasurer: TextMeasurer = rememberTextMeasurer()

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Decorative for screen readers: the texts below carry the same information.
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeight)
                .clearAndSetSemantics {},
        ) {
            // The band under the route holds the scale bar and its label at any text size.
            val tick = 4.dp.toPx()
            val labelHeight = textMeasurer.measure("0", labelStyle).size.height
            val scaleBand = labelHeight + tick + 8.dp.toPx()
            val projected = projectRoute(
                segments = route,
                width = size.width,
                height = size.height - scaleBand,
                padding = 12.dp.toPx(),
            )
            val strokeWidth = 3.dp.toPx()
            projected.segments.forEach { points ->
                drawRouteSegment(points, routeColor, strokeWidth)
            }

            val start = projected.segments.first().first()
            val end = projected.segments.last().last()
            if (pointCount > 1) {
                val half = 5.dp.toPx()
                drawRect(
                    color = endColor,
                    topLeft = Offset(end.x - half, end.y - half),
                    size = Size(half * 2, half * 2),
                )
            }
            drawCircle(
                color = routeColor,
                radius = 7.dp.toPx(),
                center = Offset(start.x, start.y),
                style = Stroke(width = 2.dp.toPx()),
            )

            val meters = if (pointCount > 1) {
                scaleBarMeters(size.width / 3 / projected.pixelsPerMeter)
            } else {
                null
            }
            if (meters != null) {
                val length = (meters * projected.pixelsPerMeter).toFloat()
                val left = 12.dp.toPx()
                val bottom = size.height - 4.dp.toPx()
                val line = 2.dp.toPx()
                drawLine(inkColor, Offset(left, bottom), Offset(left + length, bottom), line)
                drawLine(inkColor, Offset(left, bottom - tick), Offset(left, bottom), line)
                drawLine(
                    inkColor,
                    Offset(left + length, bottom - tick),
                    Offset(left + length, bottom),
                    line,
                )
                val label = textMeasurer.measure(distanceText(meters), labelStyle)
                drawText(label, topLeft = Offset(left, bottom - tick - label.size.height))
            }
        }
        if (pointCount > 1) {
            Text(
                text = stringResource(R.string.chart_route_legend),
                style = MaterialTheme.typography.labelMedium,
            )
        }
        Text(text = summary, style = MaterialTheme.typography.bodySmall)
        ChartDetails(details)
    }
}

private fun DrawScope.drawRouteSegment(
    points: List<PlotPoint>,
    color: Color,
    strokeWidth: Float,
) {
    if (points.size == 1) {
        drawCircle(color, radius = strokeWidth, center = Offset(points[0].x, points[0].y))
        return
    }
    val path = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (index in 1 until points.size) lineTo(points[index].x, points[index].y)
    }
    drawPath(
        path = path,
        color = color,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}
