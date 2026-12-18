package dev.mifitrea.ui.scale

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.mifitrea.R
import dev.mifitrea.domain.scale.ScaleMetric
import dev.mifitrea.domain.scale.ScaleReading
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

private const val MaxListed = 50

/** A series over time whose points can be selected by touch, with its text alternative. */
@Composable
internal fun TrendPanel(
    metric: ScaleMetric,
    points: List<SeriesPoint>,
    from: Instant,
    to: Instant,
    zone: ZoneId,
    unit: WeightUnit,
) {
    val locale = scaleLocale()
    val labels = unitLabels()
    var selected by remember(points) { mutableIntStateOf(points.lastIndex) }
    var asText by rememberSaveable { mutableStateOf(false) }
    val range = valueRange(points.map { it.value }) ?: return
    val shown = { value: Double -> valueText(metric, value, unit, locale, labels) }
    val low = points.minOf { it.value }
    val high = points.maxOf { it.value }

    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val ink = MaterialTheme.colorScheme.onSurface
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val ticks = listOf(range.high, (range.high + range.low) / 2, range.low)
    val tickLabels = ticks.map { measurer.measure(shown(it), labelStyle) }
    val labelHeight = tickLabels.first().size.height.toFloat()
    val gutter = tickLabels.maxOf { it.size.width } + with(density) { 8.dp.toPx() }
    val edge = with(density) { 8.dp.toPx() }
    val fractions = points.map { fraction(it.at, from, to) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(
                R.string.scale_chart_summary,
                metricName(metric),
                pluralStringResource(R.plurals.scale_records, points.size, points.size),
                shown(low),
                shown(high),
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        // Decorative for screen readers: the texts around it carry the same information.
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(190.dp)
                .clearAndSetSemantics {}
                .pointerInput(points, gutter) {
                    val xs = fractions.map { gutter + it * (size.width - gutter - edge) }
                    detectTapGestures { nearestIndex(xs, it.x)?.let { index -> selected = index } }
                }
                .pointerInput(points, gutter) {
                    val xs = fractions.map { gutter + it * (size.width - gutter - edge) }
                    detectHorizontalDragGestures { change, _ ->
                        nearestIndex(xs, change.position.x)?.let { index -> selected = index }
                    }
                },
        ) {
            val top = labelHeight / 2
            val bottom = size.height - labelHeight - 6.dp.toPx()
            fun x(f: Float) = gutter + f * (size.width - gutter - edge)
            fun y(v: Double) = bottom - ((v - range.low) / (range.high - range.low)).toFloat() * (bottom - top)
            ticks.forEachIndexed { index, tick ->
                drawLine(grid, Offset(gutter, y(tick)), Offset(size.width, y(tick)), 1.dp.toPx())
                drawText(tickLabels[index], topLeft = Offset(0f, y(tick) - labelHeight / 2))
            }
            splitByGap(points).forEach { run ->
                if (run.size > 1) {
                    val path = Path().apply {
                        run.forEachIndexed { i, p ->
                            val px = x(fraction(p.at, from, to))
                            if (i == 0) moveTo(px, y(p.value)) else lineTo(px, y(p.value))
                        }
                    }
                    drawPath(path, line, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
            points.forEachIndexed { index, p ->
                val centre = Offset(x(fractions[index]), y(p.value))
                drawCircle(line, 3.5.dp.toPx(), centre)
                if (index == selected) {
                    drawCircle(ink, 7.dp.toPx(), centre, style = Stroke(2.dp.toPx()))
                }
            }
            val start = formatDay(from.atZone(zone).toLocalDate(), locale, FormatStyle.MEDIUM)
            val endDate = to.minusSeconds(1).atZone(zone).toLocalDate()
            val end = formatDay(endDate, locale, FormatStyle.MEDIUM)
            val startLabel = measurer.measure(start, labelStyle)
            drawText(startLabel, topLeft = Offset(gutter, bottom + 6.dp.toPx()))
            if (end != start) {
                val endLabel = measurer.measure(end, labelStyle)
                val endX = size.width - endLabel.size.width
                if (endX > gutter + startLabel.size.width + 8.dp.toPx()) {
                    drawText(endLabel, topLeft = Offset(endX, bottom + 6.dp.toPx()))
                }
            }
        }
        val point = points.getOrNull(selected)
        if (point != null) {
            Text(
                stringResource(
                    R.string.scale_selected_point,
                    formatDateTime(point.at, point.reading.zone, locale),
                    shown(point.value),
                    originName(point.reading.origin),
                ),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { selected = (selected - 1).coerceAtLeast(0) }, enabled = selected > 0) {
                Text(stringResource(R.string.scale_point_previous))
            }
            OutlinedButton(
                onClick = { selected = (selected + 1).coerceAtMost(points.lastIndex) },
                enabled = selected < points.lastIndex,
            ) { Text(stringResource(R.string.scale_point_next)) }
        }
        Text(stringResource(R.string.scale_chart_gaps), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { asText = !asText }) {
            Text(stringResource(if (asText) R.string.scale_hide_text else R.string.scale_show_text))
        }
        if (asText) {
            points.takeLast(MaxListed).forEach { p ->
                Text(
                    stringResource(
                        R.string.scale_point_line,
                        formatDateTime(p.at, p.reading.zone, locale),
                        shown(p.value),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (points.size > MaxListed) {
                Text(
                    pluralStringResource(R.plurals.scale_older_not_listed, points.size - MaxListed, points.size - MaxListed),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

// ---- Trends (H10–H13) ----

private val ChangeMetrics = listOf(ScaleMetric.WEIGHT, ScaleMetric.BMI, ScaleMetric.FAT_PERCENT, ScaleMetric.MUSCLE_PERCENT)

@OptIn(ExperimentalLayoutApi::class)
internal fun LazyListScope.trendItems(
    readings: List<ScaleReading>,
    unit: WeightUnit,
    period: Period,
    anchor: LocalDate,
    metric: ScaleMetric,
    onPeriod: (Period) -> Unit,
    onAnchor: (LocalDate) -> Unit,
    onMetric: (ScaleMetric) -> Unit,
    onOpenReading: (ScaleReading) -> Unit,
    onAll: () -> Unit,
) {
    val range = periodRange(period, anchor)
    val inRange = readingsIn(readings, range)
    val first = readings.minOfOrNull { it.localDate }
    val last = readings.maxOfOrNull { it.localDate }

    item(key = "trend-period") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Period.entries.forEach { entry ->
                    FilterChip(
                        modifier = Modifier.semantics { role = Role.RadioButton },
                        selected = entry == period,
                        onClick = { onPeriod(entry) },
                        label = { Text(stringResource(periodLabel(entry))) },
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = { onAnchor(shiftAnchor(period, anchor, -1)) },
                    enabled = first != null && range.start > first,
                ) { Text(stringResource(R.string.scale_previous)) }
                Text(
                    rangeLabel(period, range, scaleLocale()),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
                OutlinedButton(
                    onClick = { onAnchor(shiftAnchor(period, anchor, 1)) },
                    enabled = last != null && range.endInclusive < last,
                ) { Text(stringResource(R.string.scale_next)) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TrendMetrics.forEach { entry ->
                    FilterChip(
                        modifier = Modifier.semantics { role = Role.RadioButton },
                        selected = entry == metric,
                        onClick = { onMetric(entry) },
                        label = { Text(metricName(entry)) },
                    )
                }
            }
        }
    }
    val points = series(inRange, metric)
    item(key = "trend-chart") {
        ScaleCard(metricName(metric)) {
            if (points.isEmpty()) {
                Text(stringResource(R.string.scale_period_empty), style = MaterialTheme.typography.bodyMedium)
                if (last != null && last !in range) {
                    TextButton(onClick = { onAnchor(last) }) { Text(stringResource(R.string.scale_go_latest)) }
                }
            } else {
                val zone = points.last().reading.zone
                val (from, to) = axisDomain(range, zone)
                TrendPanel(metric, points, from, to, zone, unit)
            }
        }
    }
    if (period != Period.DAY && inRange.isNotEmpty()) {
        item(key = "trend-changes") {
            ScaleCard(stringResource(R.string.scale_changes_title)) {
                ChangeMetrics.forEach { entry -> ChangeRow(entry, series(inRange, entry), unit) }
            }
        }
    }
    if (inRange.isNotEmpty()) {
        item(key = "trend-records-title") {
            Text(
                stringResource(R.string.scale_records_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
        }
        recordItems(inRange, unit, "trend", onOpenReading)
    }
    item(key = "trend-all") {
        OutlinedButton(onClick = onAll) { Text(stringResource(R.string.scale_all_records)) }
    }
}

@Composable
private fun ChangeRow(metric: ScaleMetric, points: List<SeriesPoint>, unit: WeightUnit) {
    val locale = scaleLocale()
    val labels = unitLabels()
    val change = change(points)
    val text = if (change == null) {
        stringResource(R.string.scale_change_none)
    } else {
        val delta = formatNumber(
            metric,
            change.delta,
            unit,
            locale,
            signed = true,
        )
        stringResource(
            R.string.scale_change_line,
            delta,
            valueText(metric, change.first.value, unit, locale, labels),
            valueText(metric, change.last.value, unit, locale, labels),
        )
    }
    LabelValue(metricName(metric), text)
}

@Composable
private fun periodLabel(period: Period): Int = when (period) {
    Period.DAY -> R.string.scale_period_day
    Period.WEEK -> R.string.scale_period_week
    Period.MONTH -> R.string.scale_period_month
}

private fun rangeLabel(period: Period, range: ClosedRange<LocalDate>, locale: Locale): String = when (period) {
    Period.DAY -> formatDay(range.start, locale)
    Period.WEEK -> "${formatDay(range.start, locale, FormatStyle.MEDIUM)} – ${formatDay(range.endInclusive, locale, FormatStyle.MEDIUM)}"
    Period.MONTH -> DateTimeFormatter.ofPattern("LLLL yyyy", locale).format(YearMonth.from(range.start))
        .replaceFirstChar { it.titlecase(locale) }
}

// ---- All records (H14, H15) ----

internal fun LazyListScope.recordItems(
    readings: List<ScaleReading>,
    unit: WeightUnit,
    keyPrefix: String,
    onOpen: (ScaleReading) -> Unit,
) {
    groupByDay(readings).forEach { (day, list) ->
        item(key = "$keyPrefix-day-$day") {
            Text(
                formatDay(day, scaleLocale()),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { heading() },
            )
        }
        items(list.size, key = { "$keyPrefix-${list[it].id}" }) { index ->
            RecordRow(list[index], unit, onOpen)
        }
    }
}

@Composable
private fun RecordRow(reading: ScaleReading, unit: WeightUnit, onOpen: (ScaleReading) -> Unit) {
    val locale = scaleLocale()
    val day = formatDay(reading.localDate, locale)
    ScaleCard(null, Modifier.semantics { stateDescription = day }.clickable(role = Role.Button) { onOpen(reading) }) {
        Column {
            Text(
                "${formatClockTime(reading.at, reading.zone, locale)} · ${valueTextOf(ScaleMetric.WEIGHT, reading.weightKg(), unit)}",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                "${originName(reading.origin)} · " +
                    stringResource(R.string.scale_report_count, indicatorCount(reading), ReportMetrics.size),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
