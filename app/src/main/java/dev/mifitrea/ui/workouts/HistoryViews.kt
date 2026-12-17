package dev.mifitrea.ui.workouts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.mifitrea.R
import java.time.Duration
import java.time.YearMonth

/** All months or one month; [month] is null for all of them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PeriodSelector(
    month: YearMonth?,
    onAllMonths: () -> Unit,
    onOneMonth: () -> Unit,
    onMonth: (YearMonth) -> Unit,
) {
    Column {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = month == null,
                onClick = onAllMonths,
                label = { Text(stringResource(R.string.history_all_months)) },
            )
            FilterChip(
                selected = month != null,
                onClick = { if (month == null) onOneMonth() },
                label = { Text(stringResource(R.string.history_one_month)) },
            )
        }
        if (month != null) {
            Text(
                text = formatMonth(month, currentLocale()),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
            )
            // Below the name, so that large text wraps instead of squeezing it.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onMonth(month.minusMonths(1)) }) {
                    Text(stringResource(R.string.history_previous_month))
                }
                OutlinedButton(onClick = { onMonth(month.plusMonths(1)) }) {
                    Text(stringResource(R.string.history_next_month))
                }
            }
        }
    }
}

/** A month without sessions, with the ways back. [latest] is null if no month has any. */
@Composable
internal fun EmptyPeriod(latest: YearMonth?, onMonth: (YearMonth) -> Unit, onAllMonths: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.history_period_empty),
                style = MaterialTheme.typography.titleMedium,
            )
            if (latest != null) {
                OutlinedButton(onClick = { onMonth(latest) }) {
                    Text(stringResource(R.string.history_go_latest))
                }
            }
            TextButton(onClick = onAllMonths) {
                Text(stringResource(R.string.history_see_all))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SummaryCard(summary: PeriodSummary) {
    val locale = currentLocale()
    SectionCard(stringResource(R.string.history_summary)) {
        Text(
            text = workoutCount(summary.count),
            style = MaterialTheme.typography.bodyMedium,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TotalMetric(
                label = stringResource(R.string.workout_active),
                value = summary.activeDuration.value?.let(::formatDuration),
                total = summary.activeDuration,
            )
            TotalMetric(
                label = stringResource(R.string.workout_distance),
                value = summary.distanceM.value?.let { formatDistance(it, locale) },
                total = summary.distanceM,
            )
            TotalMetric(
                label = stringResource(R.string.workout_energy_active),
                value = summary.activeKcal.value?.let {
                    stringResource(R.string.workout_kcal, formatWhole(it, locale))
                },
                total = summary.activeKcal,
            )
        }
        SectionTitle(stringResource(R.string.history_by_sport))
        summary.bySport.forEach { SportRow(it, summary.count) }
    }
}

@Composable
private fun workoutCount(count: Int): String =
    pluralStringResource(R.plurals.history_workouts, count, count)

/** One total, read as a single item, saying how many sessions it leaves out. */
@Composable
private fun TotalMetric(label: String, value: String?, total: PartialTotal<*>) {
    Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
        // Same look as Metric, which would be read apart from the note below.
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value ?: stringResource(R.string.workout_not_available),
            style = if (value == null) {
                MaterialTheme.typography.bodyMedium
            } else {
                MaterialTheme.typography.titleMedium
            },
        )
        if (total.incomplete) {
            Text(
                text = stringResource(R.string.history_incomplete, total.known, total.count),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SportRow(share: SportShare, total: Int) {
    val time = share.activeDuration
    val duration = time.value?.let {
        stringResource(
            if (time.incomplete) R.string.history_active_incomplete else R.string.workout_card_active,
            formatDuration(it),
        )
    } ?: stringResource(R.string.history_active_missing)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(text = sportName(share.sport), style = MaterialTheme.typography.titleSmall)
        Text(
            text = "${workoutCount(share.count)} · $duration",
            style = MaterialTheme.typography.bodyMedium,
        )
        // Share of the number of sessions, which is always known. The text above says it too.
        LinearProgressIndicator(
            progress = { share.count.toFloat() / total },
            drawStopIndicator = {},
            modifier = Modifier
                .fillMaxWidth()
                .clearAndSetSemantics {},
        )
    }
}

/** Active time of each day of [month], drawn and, on request, as text. */
@Composable
internal fun ActivityCard(month: YearMonth, days: List<DayActivity>) {
    val locale = currentLocale()
    var asText by rememberSaveable { mutableStateOf(false) }
    val active = days.filter { it.count > 0 }
    val longest = days.mapNotNull { it.activeDuration.value }.maxOrNull()
    val missing = days.any { it.activeDuration.known < it.count }
    SectionCard(stringResource(R.string.history_activity)) {
        val description = stringResource(
            R.string.history_chart_description,
            formatMonth(month, locale),
            active.size,
            days.size,
        )
        ActivityBars(
            days = days,
            axis = activityAxis(longest),
            marked = missing,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = description },
        )
        if (longest != null) {
            Text(
                text = stringResource(R.string.history_chart_longest, formatDuration(longest)),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (missing) {
            Text(
                text = stringResource(R.string.history_chart_missing),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        TextButton(onClick = { asText = !asText }) {
            Text(
                stringResource(
                    if (asText) R.string.history_hide_days else R.string.history_show_days,
                ),
            )
        }
        if (asText) {
            active.forEach { day ->
                Text(text = dayLine(day), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun dayLine(day: DayActivity): String {
    val time = day.activeDuration
    val duration = time.value?.let {
        stringResource(
            if (time.incomplete) R.string.history_active_incomplete else R.string.workout_card_active,
            formatDuration(it),
        )
    } ?: stringResource(R.string.history_active_missing)
    return stringResource(
        R.string.history_day_line,
        formatDate(day.date, currentLocale()),
        workoutCount(day.count),
        duration,
    )
}

/**
 * Bars on one duration scale, with its end and half as references and day numbers underneath. An
 * outlined mark above a bar flags sessions whose active time is not recorded; when any day has
 * one, the room for it is left free on every day.
 */
@Composable
private fun ActivityBars(days: List<DayActivity>, axis: Duration?, marked: Boolean, modifier: Modifier) {
    val bar = MaterialTheme.colorScheme.primary
    val mark = MaterialTheme.colorScheme.onSurface
    val line = MaterialTheme.colorScheme.outline
    val grid = MaterialTheme.colorScheme.outlineVariant
    val labelStyle = MaterialTheme.typography.labelSmall.copy(
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current

    val references = axis?.let { end ->
        listOf(1f to end, 0.5f to end.dividedBy(2)).map { (fraction, value) ->
            fraction to measurer.measure(formatDuration(value), labelStyle)
        }
    }.orEmpty()
    val widest = measurer.measure("30", labelStyle).size
    val labelHeight = widest.height.toFloat()
    val markHeight = with(density) { 10.dp.toPx() }
    val plotTop = labelHeight / 2 + if (marked) markHeight else 0f
    val plotBottom = plotTop + with(density) { 72.dp.toPx() }
    val height = with(density) { (plotBottom + 4.dp.toPx() + labelHeight).toDp() }

    Canvas(modifier = modifier.height(height)) {
        val gap = 6.dp.toPx()
        val left = references.maxOfOrNull { it.second.size.width + gap } ?: 0f
        val slot = (size.width - left) / days.size
        val width = slot * 0.7f
        val room = plotBottom - plotTop

        references.forEach { (fraction, label) ->
            val y = plotBottom - fraction * room
            drawLine(grid, Offset(left, y), Offset(size.width, y), 1.dp.toPx())
            drawText(label, topLeft = Offset(0f, y - label.size.height / 2))
        }
        days.forEachIndexed { index, day ->
            if (day.count == 0) return@forEachIndexed
            val x = left + index * slot + (slot - width) / 2
            val tall = barHeight(day.activeDuration.value, axis, room, 3.dp.toPx())
            drawRect(bar, Offset(x, plotBottom - tall), Size(width, tall))
            if (day.activeDuration.known < day.count) {
                drawRect(
                    color = mark,
                    topLeft = Offset(x, plotBottom - tall - markHeight),
                    size = Size(width, markHeight),
                    style = Stroke(1.dp.toPx()),
                )
            }
        }
        drawLine(line, Offset(left, plotBottom), Offset(size.width, plotBottom), 1.dp.toPx())

        dayTicks(days.size, slot, widest.width.toFloat(), gap).forEach { day ->
            val label = measurer.measure(day.toString(), labelStyle)
            val centre = left + (day - 0.5f) * slot
            val x = (centre - label.size.width / 2f)
                .coerceIn(left, maxOf(left, size.width - label.size.width))
            drawLine(line, Offset(centre, plotBottom), Offset(centre, plotBottom + 3.dp.toPx()), 1.dp.toPx())
            drawText(label, topLeft = Offset(x, plotBottom + 4.dp.toPx()))
        }
    }
}
