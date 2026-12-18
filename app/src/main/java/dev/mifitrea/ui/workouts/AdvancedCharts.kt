package dev.mifitrea.ui.workouts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mifitrea.R
import dev.mifitrea.ui.charts.ChartTimeRange
import dev.mifitrea.ui.charts.clockStyle
import dev.mifitrea.ui.charts.fractionOf
import dev.mifitrea.ui.charts.rememberClockFormat
import dev.mifitrea.ui.charts.validRanges
import java.time.Instant
import java.time.ZoneId

/** How one chart reads: texts, color and axis rules. Only presentation, no data. */
internal class SeriesChartSpec(
    val metricName: String,
    val axisLabel: String,
    val emptyText: String,
    val color: Color,
    val formatTick: (Double) -> String,
    val formatValue: (Double) -> String,
    /** Pace: the faster value (smaller) goes to the top. */
    val faster: Boolean = false,
    /** Soft area under the line, for a profile such as altitude. */
    val fill: Boolean = false,
    val steps: List<Double>? = null,
    val floorAtZero: Boolean = false,
)

/**
 * Samples against clock time. Nothing is drawn between segments, so missing data stays blank, and known
 * [pauses] are shaded and hatched. The picture is hidden from screen readers: the summary and the
 * collapsible lines under it carry the same figures as text.
 */
@Composable
internal fun SeriesChart(
    spec: SeriesChartSpec,
    segments: List<ValueSegment>,
    zoneId: ZoneId,
    sessionRange: ChartTimeRange,
    pauses: List<ChartTimeRange>,
    modifier: Modifier = Modifier,
    chartHeight: Dp = 180.dp,
) {
    val stats = remember(segments) { seriesStats(segments) }
    if (stats == null) {
        Text(spec.emptyText, style = MaterialTheme.typography.bodyMedium, modifier = modifier)
        return
    }
    val shownPauses = remember(pauses) { validRanges(pauses) }
    val domain = remember(stats, sessionRange, shownPauses) {
        val ranges = validRanges(listOf(sessionRange) + shownPauses) +
            ChartTimeRange(stats.startMillis, stats.endMillis)
        ChartTimeRange(ranges.minOf { it.startMillis }, ranges.maxOf { it.endMillis })
    }
    val axis = remember(stats, spec.steps, spec.floorAtZero) {
        niceAxis(stats.min, stats.max, steps = spec.steps, floorAtZero = spec.floorAtZero)
    }
    val axisClock = rememberClockFormat(zoneId)
    val clock = rememberClockFormat(
        zoneId,
        clockStyle(zoneId, Instant.ofEpochMilli(domain.startMillis), Instant.ofEpochMilli(domain.endMillis)),
    )

    val isolated = segments.size > 1 && segments.all { it.points.size == 1 }
    val samples = pluralStringResource(R.plurals.chart_samples, stats.count, stats.count)
    // The lowest and highest values read the same way for every series; for pace the "lowest" is the fastest.
    val summary = if (isolated) {
        stringResource(
            R.string.advanced_summary_isolated, spec.metricName, clock(stats.startMillis), clock(stats.endMillis),
            spec.formatValue(stats.min), spec.formatValue(stats.max), samples,
        )
    } else {
        stringResource(
            R.string.advanced_summary, spec.metricName, clock(stats.startMillis), clock(stats.endMillis),
            spec.formatValue(stats.min), spec.formatValue(stats.max), samples,
            pluralStringResource(R.plurals.chart_segments, segments.size, segments.size),
        )
    }
    val lines = segments.mapIndexed { index, segment ->
        val first = segment.points.first()
        if (segment.points.size == 1) {
            stringResource(R.string.advanced_point, clock(first.timeMillis), spec.formatValue(first.value))
        } else {
            stringResource(
                R.string.advanced_segment, index + 1, clock(first.timeMillis), clock(segment.points.last().timeMillis),
                spec.formatValue(segment.points.minOf { it.value }), spec.formatValue(segment.points.maxOf { it.value }),
                pluralStringResource(R.plurals.chart_samples, segment.points.size, segment.points.size),
            )
        }
    } + shownPauses.map {
        stringResource(R.string.chart_heart_pause, clock(it.startMillis), clock(it.endMillis))
    }

    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val pauseColor = MaterialTheme.colorScheme.onSurfaceVariant
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val lineColor = spec.color

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(spec.axisLabel, style = MaterialTheme.typography.labelMedium)
        Canvas(Modifier.fillMaxWidth().height(chartHeight).clearAndSetSemantics {}) {
            val yLabels = axis.ticks.map { it to measurer.measure(spec.formatTick(it), labelStyle) }
            val labelHeight = yLabels.first().second.size.height.toFloat()
            val gap = 6.dp.toPx()
            val dot = 3.dp.toPx()
            val left = yLabels.maxOf { it.second.size.width } + gap
            val right = size.width - dot
            val top = labelHeight / 2
            val bottom = size.height - labelHeight - gap
            if (right <= left || bottom <= top) return@Canvas

            val plotLeft = left + dot
            fun x(time: Long): Float = plotLeft + domain.fractionOf(time) * (right - plotLeft)
            fun y(value: Double): Float {
                val f = axis.fractionOf(value)
                return if (spec.faster) top + f * (bottom - top) else bottom - f * (bottom - top)
            }

            shownPauses.forEach { pause ->
                val start = x(pause.startMillis)
                drawHatchedBand(start, top, x(pause.endMillis) - start, bottom - top, pauseColor)
            }

            // Grid lines first, then the labels from the top down, skipping one that would overlap the last.
            val rows = yLabels.map { (value, label) -> y(value) to label }.sortedBy { it.first }
            rows.forEach { (lineY, _) ->
                drawLine(gridColor, Offset(left, lineY), Offset(size.width, lineY), 1.dp.toPx())
            }
            var lastLabelBottom = -Float.MAX_VALUE
            rows.forEach { (lineY, label) ->
                val labelTop = lineY - labelHeight / 2
                if (labelTop >= lastLabelBottom) {
                    drawText(label, topLeft = Offset(0f, labelTop))
                    lastLabelBottom = labelTop + labelHeight
                }
            }

            segments.forEach { segment ->
                val points = segment.points.map { Offset(x(it.timeMillis), y(it.value)) }
                if (points.size == 1) {
                    drawCircle(lineColor, radius = dot * 1.3f, center = points[0])
                    return@forEach
                }
                val line = Path().apply {
                    moveTo(points[0].x, points[0].y)
                    for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
                }
                if (spec.fill) {
                    val area = Path().apply {
                        addPath(line)
                        lineTo(points.last().x, bottom)
                        lineTo(points.first().x, bottom)
                        close()
                    }
                    drawPath(
                        area,
                        Brush.verticalGradient(
                            listOf(lineColor.copy(alpha = 0.28f), lineColor.copy(alpha = 0.02f)),
                            startY = top, endY = bottom,
                        ),
                    )
                }
                drawPath(
                    line, lineColor,
                    style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                // Ends of a segment, so that a short run stays visible and a gap reads as a gap.
                drawCircle(lineColor, radius = dot, center = points.first())
                drawCircle(lineColor, radius = dot, center = points.last())
            }

            val labelTop = bottom + gap
            if (domain.startMillis == domain.endMillis) {
                val one = measurer.measure(axisClock(domain.startMillis), labelStyle)
                val labelX = (x(domain.startMillis) - one.size.width / 2)
                    .coerceAtMost(size.width - one.size.width).coerceAtLeast(0f)
                drawText(one, topLeft = Offset(labelX, labelTop))
            } else {
                val start = measurer.measure(axisClock(domain.startMillis), labelStyle)
                val end = measurer.measure(axisClock(domain.endMillis), labelStyle)
                val middleTime = domain.startMillis + (domain.endMillis - domain.startMillis) / 2
                val middle = measurer.measure(axisClock(middleTime), labelStyle)
                val endX = size.width - end.size.width
                val middleX = x(middleTime) - middle.size.width / 2
                drawText(start, topLeft = Offset(left, labelTop))
                if (endX >= left + start.size.width + gap) drawText(end, topLeft = Offset(endX, labelTop))
                if (middleX >= left + start.size.width + gap && middleX + middle.size.width + gap <= endX) {
                    drawText(middle, topLeft = Offset(middleX, labelTop))
                }
            }
        }
        if (shownPauses.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Canvas(Modifier.size(width = 24.dp, height = 16.dp).clearAndSetSemantics {}) {
                    drawHatchedBand(0f, 0f, size.width, size.height, pauseColor)
                }
                Text(stringResource(R.string.chart_heart_pause_legend), style = MaterialTheme.typography.labelMedium)
            }
        }
        Text(summary, style = MaterialTheme.typography.bodySmall)
        AdvancedDetails(lines)
    }
}

/**
 * Timeline of the whole session: pauses as hatched blocks with dashed edges, and stretches without samples
 * outlined with a dotted border. The two differ by pattern, not only by color.
 */
@Composable
internal fun InterruptionTimeline(
    interruptions: Interruptions,
    sessionRange: ChartTimeRange,
    modifier: Modifier = Modifier,
) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val pauseColor = MaterialTheme.colorScheme.onSurfaceVariant
    val gapColor = MaterialTheme.colorScheme.error
    val active = MaterialTheme.colorScheme.primary
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.fillMaxWidth().height(36.dp).clearAndSetSemantics {}) {
            val radius = CornerRadius(8.dp.toPx())
            drawRoundRect(track, size = size, cornerRadius = radius)
            // The recorded part of the session, below the interruptions.
            drawRoundRect(active.copy(alpha = 0.35f), size = size, cornerRadius = radius)
            fun x(millis: Long): Float = sessionRange.fractionOf(millis).coerceIn(0f, 1f) * size.width
            interruptions.pauses.forEach {
                val start = x(it.start.toEpochMilli())
                drawHatchedBand(start, 0f, (x(it.end.toEpochMilli()) - start).coerceAtLeast(2.dp.toPx()), size.height, pauseColor)
            }
            interruptions.gaps.forEach {
                val start = x(it.interval.start.toEpochMilli())
                val width = (x(it.interval.end.toEpochMilli()) - start).coerceAtLeast(2.dp.toPx())
                drawRect(
                    gapColor,
                    Offset(start, 1.dp.toPx()),
                    Size(width, size.height - 2.dp.toPx()),
                    style = Stroke(
                        width = 2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx())),
                    ),
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Canvas(Modifier.size(width = 24.dp, height = 16.dp).clearAndSetSemantics {}) {
                    drawHatchedBand(0f, 0f, size.width, size.height, pauseColor)
                }
                Text(stringResource(R.string.advanced_legend_pause), style = MaterialTheme.typography.labelMedium)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Canvas(Modifier.size(width = 24.dp, height = 16.dp).clearAndSetSemantics {}) {
                    drawRect(
                        gapColor,
                        style = Stroke(
                            width = 2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx())),
                        ),
                    )
                }
                Text(stringResource(R.string.advanced_legend_gap), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** Tinted, hatched and closed by dashed edges: the pattern does not depend on color. */
internal fun DrawScope.drawHatchedBand(left: Float, top: Float, width: Float, height: Float, color: Color) {
    drawRect(color.copy(alpha = 0.14f), Offset(left, top), Size(width, height))
    clipRect(left, top, left + width, top + height) {
        val spacing = 7.dp.toPx()
        var x = left - height
        while (x < left + width) {
            drawLine(
                color = color.copy(alpha = 0.55f),
                start = Offset(x, top + height),
                end = Offset(x + height, top),
                strokeWidth = 1.dp.toPx(),
            )
            x += spacing
        }
    }
    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
    for (edge in listOf(left, left + width)) {
        drawLine(color, Offset(edge, top), Offset(edge, top + height), 1.5.dp.toPx(), pathEffect = dash)
    }
}

/** Long series would freeze the screen and be tiring to listen to. */
private const val MAX_DETAIL_LINES = 50

/**
 * Collapsible text version of a chart, closed at first. Its button says "data" so that it can never be mistaken
 * for the one under the heart-rate or route charts.
 */
@Composable
internal fun AdvancedDetails(lines: List<String>) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column {
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(if (expanded) R.string.advanced_details_hide else R.string.advanced_details_show))
        }
        if (expanded) {
            lines.take(MAX_DETAIL_LINES).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            val hidden = lines.size - MAX_DETAIL_LINES
            if (hidden > 0) {
                Text(
                    pluralStringResource(R.plurals.chart_details_more, hidden, hidden),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
