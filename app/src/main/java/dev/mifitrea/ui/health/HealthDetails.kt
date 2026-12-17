package dev.mifitrea.ui.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mifitrea.R
import dev.mifitrea.ui.charts.ChartDetails
import dev.mifitrea.ui.charts.ChartHeartRateSample
import dev.mifitrea.ui.charts.ChartHeartRateSegment
import dev.mifitrea.ui.charts.HeartRateChart
import dev.mifitrea.ui.workouts.formatDate
import dev.mifitrea.ui.workouts.formatDuration
import dev.mifitrea.ui.workouts.formatTime
import dev.mifitrea.ui.workouts.formatWhole
import java.time.Duration
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

/** Frame of a detail page: back button, its own title and a scrollable body. */
@Composable
internal fun HealthDetailFrame(card: HealthCard, onBack: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.health_back)) }
        Text(cardTitle(card), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        content()
    }
}

@Composable
private fun UpdatedLine(data: HealthData, locale: Locale) {
    data.updatedAt?.let {
        Text(
            stringResource(R.string.health_updated, dev.mifitrea.ui.workouts.formatDateTime(it, data.zone, locale)),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** F01 rings, F62 week summary and F64 goals per day. */
@Composable
internal fun ActivityDetail(data: HealthData, goals: HealthGoals, today: LocalDate, locale: Locale) {
    val days = (6 downTo 0L).map { today.minusDays(it) }
    val byDay = data.activity.associateBy { it.day }
    Text(stringResource(R.string.health_week_title), style = MaterialTheme.typography.titleMedium)
    val steps = days.map { byDay[it]?.steps?.toDouble() }
    val none = stringResource(R.string.health_no_data_day)
    val lines = days.map { d ->
        val a = byDay[d]
        val value = a?.steps?.let { formatWhole(it.toDouble(), locale) } ?: none
        val met = a?.let { goalsReached(it, goals) }?.let { " · " + stringResource(R.string.health_goals_met_day, it) }.orEmpty()
        stringResource(R.string.health_series_line, formatDate(d, locale), "${stringResource(R.string.health_steps)} $value$met")
    }
    DayBars(days, steps, lines.joinToString(". "), locale)
    ChartDetails(lines)
    val cmp = weekComparison(data.activity, today)
    Text(
        if (cmp == null) stringResource(R.string.health_week_no_compare)
        else {
            val avg = formatWhole(cmp.currentAvgSteps, locale)
            val change = cmp.changePercent
            when {
                change == null -> stringResource(R.string.health_week_compare_na, avg)
                else -> stringResource(
                    R.string.health_week_compare, avg,
                    when {
                        change > 0 -> stringResource(R.string.health_week_compare_more, change)
                        change < 0 -> stringResource(R.string.health_week_compare_less, -change)
                        else -> stringResource(R.string.health_week_compare_same)
                    },
                )
            }
        },
        style = MaterialTheme.typography.bodyLarge,
    )
    val g = goalSummary(data.activity.filter { it.day in days.first()..today }, goals)
    Text(
        if (g.daysWithData == 0) stringResource(R.string.health_goals_reached_none)
        else stringResource(R.string.health_goals_reached, g.allMet, g.daysWithData),
        style = MaterialTheme.typography.bodyLarge,
    )
    UpdatedLine(data, locale)
}

/** F56–F58 sleep: duration, score, stage distribution, timeline, efficiency, regularity. */
@Composable
internal fun SleepDetail(data: HealthData, locale: Locale) {
    val night = data.sleep.maxByOrNull { it.day } ?: return
    val summary = sleepSummary(night)
    val percents = stagePercents(summary)
    Text(stringResource(R.string.health_sleep_night, formatDate(night.day, locale)), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.health_sleep_asleep, formatDuration(summary.asleep)), style = MaterialTheme.typography.headlineSmall)
    Text(night.score?.let { stringResource(R.string.health_sleep_score, it) } ?: stringResource(R.string.health_sleep_no_score))
    val stageLines = SleepStage.entries.map {
        stringResource(R.string.health_sleep_stage_line, stageName(it), formatDuration(summary.perStage.getValue(it)), percents[it] ?: 0)
    }
    StageBar(summary, stageLines.joinToString(". "))
    stageLines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
    val spanLines = night.spans.map {
        stringResource(R.string.health_sleep_span_line, formatTime(it.start, night.zone, locale), formatTime(it.end, night.zone, locale), stageName(it.stage))
    }
    SleepTimeline(night, spanLines.joinToString(". "))
    ChartDetails(spanLines)
    Text(stringResource(R.string.health_sleep_in_bed, formatDuration(summary.inBed)))
    summary.efficiencyPercent?.let { Text(stringResource(R.string.health_sleep_efficiency, it)) }
    Text(stringResource(R.string.health_sleep_awakenings, summary.awakenings))
    night.latency?.let { Text(stringResource(R.string.health_sleep_latency, formatDuration(it))) }
    val spread = bedtimeSpreadMinutes(data.sleep)
    Text(
        if (spread == null) stringResource(R.string.health_sleep_regularity_na)
        else stringResource(R.string.health_sleep_regularity, formatDuration(Duration.ofMinutes(spread.toLong())), data.sleep.size),
    )
    UpdatedLine(data, locale)
}

private fun heartSegments(points: List<TimedValue>): List<ChartHeartRateSegment> {
    // Readings more than 30 min apart are a gap.
    val runs = mutableListOf<MutableList<ChartHeartRateSample>>()
    var previous: TimedValue? = null
    for (p in points.sortedBy { it.time }) {
        if (previous == null || p.time.epochSecond - previous.time.epochSecond > 1800) runs.add(mutableListOf())
        runs.last().add(ChartHeartRateSample(p.time.toEpochMilli(), p.value.roundToInt()))
        previous = p
    }
    return runs.map(::ChartHeartRateSegment)
}

@Composable
internal fun HeartDetail(data: HealthData, locale: Locale) {
    val points = latestDayPoints(data.heartRate, data.zone)
    val stats = seriesStats(points) ?: return
    Text(stringResource(R.string.health_hr_last, stats.last.value.roundToInt()), style = MaterialTheme.typography.headlineSmall)
    HeartRateChart(heartSegments(points), data.zone)
    Text(stringResource(R.string.health_hr_range, stats.min.roundToInt(), stats.max.roundToInt(), stats.avg.roundToInt()))
    Text(stringResource(R.string.health_hr_zones_pending), style = MaterialTheme.typography.bodyMedium)
    UpdatedLine(data, locale)
}

@Composable
private fun seriesLines(points: List<TimedValue>, data: HealthData, locale: Locale, value: @Composable (Double) -> String): List<String> =
    spread(points, 24).map { stringResource(R.string.health_series_line, formatTime(it.time, data.zone, locale), value(it.value)) }

@Composable
internal fun Spo2Detail(data: HealthData, locale: Locale) {
    val points = latestDayPoints(data.spo2, data.zone)
    val stats = seriesStats(points) ?: return
    Text(stringResource(R.string.health_spo2_last, formatWhole(stats.last.value, locale)), style = MaterialTheme.typography.headlineSmall)
    val lines = seriesLines(points, data, locale) { stringResource(R.string.health_spo2_last, formatWhole(it, locale)) }
    TimeLine(points, 80.0, 100.0, lines.joinToString(". "), height = 140.dp)
    ChartDetails(lines)
    Text(stringResource(R.string.health_spo2_range, formatWhole(stats.min, locale), formatWhole(stats.max, locale), formatWhole(stats.avg, locale)))
    UpdatedLine(data, locale)
}

@Composable
internal fun StressDetail(data: HealthData, locale: Locale) {
    val points = latestDayPoints(data.stress, data.zone)
    val stats = seriesStats(points) ?: return
    Text(
        stringResource(R.string.health_stress_last, stats.last.value.roundToInt(), stressName(stressBand(stats.last.value))),
        style = MaterialTheme.typography.headlineSmall,
    )
    val lines = seriesLines(points, data, locale) { stringResource(R.string.health_stress_last, it.roundToInt(), stressName(stressBand(it))) }
    TimeLine(points, 0.0, 100.0, lines.joinToString(". "), height = 140.dp)
    ChartDetails(lines)
    StressBand.entries.forEach { band ->
        val n = points.count { stressBand(it.value) == band }
        Text(stringResource(R.string.health_series_line, stressName(band), n.toString()), style = MaterialTheme.typography.bodyMedium)
    }
    Text(stringResource(R.string.health_stress_bands_note), style = MaterialTheme.typography.bodySmall)
    UpdatedLine(data, locale)
}

@Composable
internal fun VitalityDetail(data: HealthData, today: LocalDate, locale: Locale) {
    val days = (6 downTo 0L).map { today.minusDays(it) }
    val byDay = data.vitality.associateBy { it.day }
    val total = vitalityWeek(data.vitality, today) ?: return
    Text(stringResource(R.string.health_vitality_week, total), style = MaterialTheme.typography.headlineSmall)
    val none = stringResource(R.string.health_no_data_day)
    val lines = days.map { d ->
        stringResource(R.string.health_series_line, formatDate(d, locale), byDay[d]?.points?.toString() ?: none)
    }
    DayBars(days, days.map { byDay[it]?.points?.toDouble() }, lines.joinToString(". "), locale)
    ChartDetails(lines)
    EffortLevel.entries.forEach { level ->
        val sum = data.vitality.filter { it.day in days.first()..today }.mapNotNull { it.byLevel[level] }.takeIf { it.isNotEmpty() }?.sum()
        if (sum != null) Text(stringResource(R.string.health_vitality_level, levelName(level), sum))
    }
    UpdatedLine(data, locale)
}
