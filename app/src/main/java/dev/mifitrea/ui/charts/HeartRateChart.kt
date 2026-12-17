package dev.mifitrea.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import java.time.Instant
import java.time.ZoneId

/**
 * Heart rate (bpm) against clock time. Nothing is drawn between segments, so missing data stays
 * blank. Known [pauses] are shaded, which tells them apart from missing data.
 *
 * @param zoneId zone or offset recorded with the session, used for the clock times.
 * @param sessionRange start and end of the session; without it the axis spans the samples.
 */
@Composable
fun HeartRateChart(
    segments: List<ChartHeartRateSegment>,
    zoneId: ZoneId,
    modifier: Modifier = Modifier,
    sessionRange: ChartTimeRange? = null,
    pauses: List<ChartTimeRange> = emptyList(),
    chartHeight: Dp = 200.dp,
) {
    val series = remember(segments) { cleanHeartRate(segments) }
    val stats = remember(series) { heartRateStats(series) }
    if (stats == null) {
        Text(
            text = stringResource(R.string.chart_heart_empty),
            style = MaterialTheme.typography.bodyMedium,
            modifier = modifier,
        )
        return
    }

    val shownPauses = remember(pauses) { validRanges(pauses) }
    val domain = remember(stats, sessionRange, shownPauses) {
        timeDomain(stats, sessionRange, shownPauses)
    }
    val axis = remember(stats) { bpmAxis(stats.minBpm, stats.maxBpm) }
    // Axis labels stay short; the texts add date or offset when a time alone would be ambiguous.
    val axisClock = rememberClockFormat(zoneId)
    val clock = rememberClockFormat(
        zoneId,
        clockStyle(
            zoneId,
            Instant.ofEpochMilli(domain.startMillis),
            Instant.ofEpochMilli(domain.endMillis),
        ),
    )

    val isolated = series.size > 1 && series.all { it.samples.size == 1 }
    val sampleCount =
        pluralStringResource(R.plurals.chart_samples, stats.sampleCount, stats.sampleCount)
    val summary = if (isolated) {
        stringResource(
            R.string.chart_heart_summary_isolated,
            clock(stats.startMillis),
            clock(stats.endMillis),
            stats.minBpm,
            stats.maxBpm,
            sampleCount,
        )
    } else {
        stringResource(
            R.string.chart_heart_summary,
            clock(stats.startMillis),
            clock(stats.endMillis),
            stats.minBpm,
            stats.maxBpm,
            sampleCount,
            pluralStringResource(R.plurals.chart_segments, series.size, series.size),
        )
    }
    val segmentLines = series.mapIndexed { index, segment ->
        val count = segment.samples.size
        if (count == 1) {
            val sample = segment.samples.single()
            stringResource(R.string.chart_heart_point, clock(sample.timeMillis), sample.bpm)
        } else stringResource(
            R.string.chart_heart_segment,
            index + 1,
            clock(segment.samples.first().timeMillis),
            clock(segment.samples.last().timeMillis),
            segment.samples.minOf { it.bpm },
            segment.samples.maxOf { it.bpm },
            pluralStringResource(R.plurals.chart_samples, count, count),
        )
    }
    val pauseLines = shownPauses.map {
        stringResource(R.string.chart_heart_pause, clock(it.startMillis), clock(it.endMillis))
    }

    val lineColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val pauseColor = MaterialTheme.colorScheme.tertiary
    val labelStyle = MaterialTheme.typography.labelSmall.copy(
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val textMeasurer = rememberTextMeasurer()

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.chart_heart_axis),
            style = MaterialTheme.typography.labelMedium,
        )
        // Decorative for screen readers: the texts below carry the same information.
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeight)
                .clearAndSetSemantics {},
        ) {
            val yLabels = axis.ticks.map { it to textMeasurer.measure(it.toString(), labelStyle) }
            val labelHeight = yLabels.first().second.size.height.toFloat()
            val gap = 6.dp.toPx()
            val dotRadius = 3.dp.toPx()
            val left = yLabels.maxOf { it.second.size.width } + gap
            val right = size.width - dotRadius
            val top = labelHeight / 2
            val bottom = size.height - labelHeight - gap
            if (right <= left || bottom <= top) return@Canvas

            val plotLeft = left + dotRadius
            fun x(time: Long): Float = plotLeft + domain.fractionOf(time) * (right - plotLeft)
            fun y(bpm: Int): Float = bottom - axis.fractionOf(bpm) * (bottom - top)

            // Behind the grid and the series, so that neither is covered.
            shownPauses.forEach { pause ->
                val start = x(pause.startMillis)
                drawPause(start, top, x(pause.endMillis) - start, bottom - top, pauseColor)
            }

            var lastLabelTop = Float.MAX_VALUE
            yLabels.forEach { (bpm, label) ->
                val lineY = y(bpm)
                drawLine(gridColor, Offset(left, lineY), Offset(size.width, lineY), 1.dp.toPx())
                // Large font scales: skip labels that would overlap the one below.
                if (lineY + labelHeight / 2 <= lastLabelTop) {
                    drawText(label, topLeft = Offset(0f, lineY - labelHeight / 2))
                    lastLabelTop = lineY - labelHeight / 2
                }
            }

            series.forEach { segment ->
                val points = segment.samples.map { Offset(x(it.timeMillis), y(it.bpm)) }
                if (points.size == 1) {
                    drawCircle(lineColor, radius = dotRadius, center = points[0])
                } else {
                    val path = Path().apply {
                        moveTo(points[0].x, points[0].y)
                        for (index in 1 until points.size) lineTo(points[index].x, points[index].y)
                    }
                    drawPath(
                        path = path,
                        color = lineColor,
                        style = Stroke(
                            width = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                }
            }

            val labelTop = bottom + gap
            if (domain.startMillis == domain.endMillis) {
                val label = textMeasurer.measure(axisClock(domain.startMillis), labelStyle)
                val labelX = (x(domain.startMillis) - label.size.width / 2)
                    .coerceAtMost(size.width - label.size.width)
                    .coerceAtLeast(0f)
                drawText(label, topLeft = Offset(labelX, labelTop))
            } else {
                val start = textMeasurer.measure(axisClock(domain.startMillis), labelStyle)
                val end = textMeasurer.measure(axisClock(domain.endMillis), labelStyle)
                val middleTime = domain.startMillis + (domain.endMillis - domain.startMillis) / 2
                val middle = textMeasurer.measure(axisClock(middleTime), labelStyle)
                val endX = size.width - end.size.width
                val middleX = x(middleTime) - middle.size.width / 2
                drawText(start, topLeft = Offset(left, labelTop))
                if (endX >= left + start.size.width + gap) {
                    drawText(end, topLeft = Offset(endX, labelTop))
                }
                if (middleX >= left + start.size.width + gap &&
                    middleX + middle.size.width + gap <= endX
                ) {
                    drawText(middle, topLeft = Offset(middleX, labelTop))
                }
            }
        }
        if (shownPauses.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Canvas(modifier = Modifier.size(width = 24.dp, height = 16.dp)) {
                    drawPause(0f, 0f, size.width, size.height, pauseColor)
                }
                Text(
                    text = stringResource(R.string.chart_heart_pause_legend),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        Text(text = summary, style = MaterialTheme.typography.bodySmall)
        ChartDetails(segmentLines + pauseLines)
    }
}

/**
 * A pause: tinted, hatched and closed by dashed edges. The pattern does not depend on colour, and
 * unlike the grid lines it is diagonal or vertical.
 */
private fun DrawScope.drawPause(left: Float, top: Float, width: Float, height: Float, color: Color) {
    drawRect(color.copy(alpha = 0.12f), Offset(left, top), Size(width, height))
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
        drawLine(
            color = color,
            start = Offset(edge, top),
            end = Offset(edge, top + height),
            strokeWidth = 1.5.dp.toPx(),
            pathEffect = dash,
        )
    }
}
