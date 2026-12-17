package dev.mifitrea.ui.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mifitrea.R
import dev.mifitrea.domain.scale.ScaleOrigin
import dev.mifitrea.domain.scale.ScaleReading
import dev.mifitrea.ui.charts.ChartDetails
import dev.mifitrea.ui.workouts.formatDate
import dev.mifitrea.ui.workouts.formatDateTime
import dev.mifitrea.ui.workouts.formatDuration
import dev.mifitrea.ui.workouts.formatWhole
import java.time.Duration
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Ids of the extra pages; they share the detail slot of [HealthScreen] through its `openCard` state. */
internal object ParityPage {
    const val PREFIX = "PARITY_"
    const val SUMMARY = "PARITY_SUMMARY"
    const val LOAD = "PARITY_LOAD"
    const val VO2 = "PARITY_VO2"
    const val WEIGHT = "PARITY_WEIGHT"
    fun isParity(id: String?) = id != null && id.startsWith(PREFIX)
}

/** Entry card of the main list: one button per extra page. Contains no values, so it never claims data. */
@Composable
internal fun ParityHealthHub(onOpen: (String) -> Unit) {
    HealthCardFrame(stringResource(R.string.parity_hub_title)) {
        listOf(
            Triple(ParityPage.SUMMARY, R.string.parity_hub_summary, "parity_open_summary"),
            Triple(ParityPage.LOAD, R.string.parity_hub_load, "parity_open_load"),
            Triple(ParityPage.VO2, R.string.parity_hub_vo2, "parity_open_vo2"),
            Triple(ParityPage.WEIGHT, R.string.parity_hub_weight, "parity_open_weight"),
        ).forEach { (page, label, tag) ->
            OutlinedButton(
                onClick = { onOpen(page) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag),
            ) { Text(stringResource(label)) }
        }
    }
}

@Composable
private fun ParityFrame(title: Int, onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TextButton(onClick = onBack, modifier = Modifier.testTag("parity_back")) { Text(stringResource(R.string.health_back)) }
        Text(stringResource(title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        content()
    }
}

/** Router of the extra pages. [data] and [readings] are the ones the screen already shows, in the same mode. */
@Composable
internal fun ParityHealthPage(
    page: String,
    data: HealthData?,
    readings: List<ScaleReading>,
    extras: ParityHealthExtras,
    goals: HealthGoals,
    today: LocalDate,
    locale: Locale,
    onBack: () -> Unit,
    onAddWeight: () -> Unit,
) {
    when (page) {
        ParityPage.SUMMARY -> ParityFrame(R.string.parity_summary_title, onBack) { ParitySummaryPage(data, readings, goals, today, locale) }
        ParityPage.LOAD -> ParityFrame(R.string.parity_load_title, onBack) { ParityLoadPage(extras, today, locale) }
        ParityPage.VO2 -> ParityFrame(R.string.parity_vo2_title, onBack) { ParityVo2Page(extras, today, locale) }
        ParityPage.WEIGHT -> ParityFrame(R.string.parity_weight_title, onBack) { ParityWeightPage(readings, locale, onAddWeight) }
        else -> onBack()
    }
}

// ---- F62 ----

@Composable
private fun changeText(metric: PeriodMetric): String {
    val change = metric.changePercent
    return when {
        change == null -> stringResource(R.string.parity_change_na)
        change > 0 -> stringResource(R.string.parity_change_up, change)
        change < 0 -> stringResource(R.string.parity_change_down, -change)
        else -> stringResource(R.string.parity_change_same)
    }
}

@Composable
private fun ParitySummaryPage(data: HealthData?, readings: List<ScaleReading>, goals: HealthGoals, today: LocalDate, locale: Locale) {
    var days by rememberSaveable { mutableIntStateOf(7) }
    val summary = periodSummary(data, readings, today, days)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(7 to R.string.parity_period_7, 30 to R.string.parity_period_30).forEach { (n, label) ->
            FilterChip(
                selected = days == n,
                onClick = { days = n },
                label = { Text(stringResource(label)) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("parity_period_$n"),
            )
        }
    }
    Text(stringResource(R.string.parity_summary_intro, days, days), style = MaterialTheme.typography.bodyMedium)
    if (!summary.hasAnything) {
        Text(stringResource(R.string.parity_summary_none), style = MaterialTheme.typography.bodyLarge)
        return
    }
    val none = stringResource(R.string.health_no_data_day)
    @Composable fun whole(v: Double?) = v?.let { formatWhole(it, locale) } ?: none
    @Composable fun mins(v: Double?) = v?.let { stringResource(R.string.parity_fmt_minutes, formatWhole(it, locale)) } ?: none
    @Composable fun sleep(v: Double?) = v?.let { formatDuration(Duration.ofMinutes(it.roundToInt().toLong())) } ?: none
    @Composable fun kg(v: Double?) = v?.let { stringResource(R.string.parity_fmt_kg, oneDecimal(it, locale)) } ?: none

    @Composable
    fun line(label: Int, metric: PeriodMetric, format: @Composable (Double?) -> String, change: String = changeText(metric)) {
        val text = stringResource(R.string.parity_metric_line, stringResource(label), format(metric.current), format(metric.previous), change)
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.semantics(mergeDescendants = true) {})
    }
    line(R.string.parity_metric_steps, summary.steps, { whole(it) })
    line(R.string.parity_metric_minutes, summary.activeMinutes, { mins(it) })
    line(R.string.parity_metric_sleep, summary.sleepMinutes, { sleep(it) })
    line(R.string.parity_metric_vitality, summary.vitality, { whole(it) })
    val w = summary.weightKg
    val weightChange = if (w.current != null && w.previous != null) {
        val d = w.current - w.previous
        stringResource(R.string.parity_fmt_kg, (if (d > 0) "+" else if (d < 0) "−" else "") + oneDecimal(abs(d), locale))
    } else stringResource(R.string.parity_change_na)
    line(R.string.parity_metric_weight, w, { kg(it) }, weightChange)
    val g = goalSummary(data?.activity.orEmpty().filter { it.day in today.minusDays(days - 1L)..today }, goals)
    Text(
        if (g.daysWithData == 0) stringResource(R.string.health_goals_reached_none)
        else stringResource(R.string.health_goals_reached, g.allMet, g.daysWithData),
        style = MaterialTheme.typography.bodyLarge,
    )
    Text(stringResource(R.string.parity_summary_note), style = MaterialTheme.typography.bodySmall)
}

// ---- F21 ----

@Composable
private fun ParityLoadPage(extras: ParityHealthExtras, today: LocalDate, locale: Locale) {
    val week = loadWeek(extras.trainingLoad, today)
    if (week == null) {
        Text(stringResource(R.string.parity_load_none), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("parity_load_none"))
        return
    }
    Text(stringResource(R.string.parity_load_week, week.total), style = MaterialTheme.typography.headlineSmall)
    Text(stringResource(R.string.parity_load_days, week.recordedDays))
    Text(
        when (week.trend) {
            Trend.UP -> stringResource(R.string.parity_load_trend_up, week.previousTotal ?: 0)
            Trend.DOWN -> stringResource(R.string.parity_load_trend_down, week.previousTotal ?: 0)
            Trend.SAME -> stringResource(R.string.parity_load_trend_same, week.previousTotal ?: 0)
            null -> stringResource(R.string.parity_load_trend_none)
        },
    )
    val days = (6 downTo 0L).map { today.minusDays(it) }
    val byDay = extras.trainingLoad.associateBy { it.day }
    val none = stringResource(R.string.health_no_data_day)
    val lines = days.map { stringResource(R.string.health_series_line, formatDate(it, locale), byDay[it]?.load?.toString() ?: none) }
    DayBars(days, days.map { byDay[it]?.load?.toDouble() }, lines.joinToString(". "), locale)
    ChartDetails(lines)
    Text(
        extras.source?.let { stringResource(R.string.parity_source, it) } ?: stringResource(R.string.parity_source_unknown),
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(stringResource(R.string.parity_load_level_note), style = MaterialTheme.typography.bodySmall)
}

// ---- F22 ----

@Composable
private fun ParityVo2Page(extras: ParityHealthExtras, today: LocalDate, locale: Locale) {
    var monthly by rememberSaveable { mutableStateOf(false) }
    val periodDays = if (monthly) 30 else 7
    val view = vo2View(extras.vo2, today, periodDays)
    if (view == null) {
        Text(stringResource(R.string.parity_vo2_none), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("parity_vo2_none"))
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(!monthly, { monthly = false }, { Text(stringResource(R.string.parity_vo2_week)) }, Modifier.heightIn(min = 48.dp).testTag("parity_vo2_week"))
        FilterChip(monthly, { monthly = true }, { Text(stringResource(R.string.parity_vo2_month)) }, Modifier.heightIn(min = 48.dp).testTag("parity_vo2_month"))
    }
    Text(
        stringResource(R.string.parity_vo2_latest, oneDecimal(view.latest.mlKgMin, locale), formatDate(view.latest.day, locale)),
        style = MaterialTheme.typography.headlineSmall,
    )
    val change = view.change
    Text(
        if (change == null) stringResource(R.string.parity_vo2_change_na)
        else stringResource(R.string.parity_vo2_change, (if (change > 0) "+" else if (change < 0) "−" else "") + oneDecimal(abs(change), locale)),
        style = MaterialTheme.typography.bodyLarge,
    )
    val from = today.minusDays(periodDays - 1L)
    val shown = extras.vo2.filter { it.day in from..today }.sortedBy { it.day }
    if (shown.size >= 2) {
        val zone = java.time.ZoneOffset.UTC
        val points = shown.map { TimedValue(zoneOf(it.day, zone), it.mlKgMin) }
        val lines = shown.map { stringResource(R.string.health_series_line, formatDate(it.day, locale), oneDecimal(it.mlKgMin, locale)) }
        val lo = shown.minOf { it.mlKgMin }
        val hi = shown.maxOf { it.mlKgMin }
        TimeLine(points, lo - 1, hi + 1, lines.joinToString(". "), maxGapSeconds = 40L * 86400, height = 140.dp)
        ChartDetails(lines)
    } else {
        Text(stringResource(R.string.parity_vo2_few), style = MaterialTheme.typography.bodyMedium)
    }
    Text(stringResource(R.string.parity_vo2_scale_note), style = MaterialTheme.typography.bodySmall)
    extras.source?.let { Text(stringResource(R.string.parity_source, it), style = MaterialTheme.typography.bodyMedium) }
}

// ---- F51–F53 ----

@Composable
private fun ParityWeightPage(readings: List<ScaleReading>, locale: Locale, onAdd: () -> Unit) {
    var pounds by rememberSaveable { mutableStateOf(false) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    val unit = stringResource(if (pounds) R.string.parity_unit_lb else R.string.parity_unit_kg)
    fun fmt(kg: Double) = oneDecimal(kgToUnit(kg, pounds), locale) + " " + unit

    // Menu (F53): unit, all data, add data. Plain buttons, so TalkBack and keyboards reach them.
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(false to R.string.parity_unit_kg, true to R.string.parity_unit_lb).forEach { (lb, label) ->
            FilterChip(
                selected = pounds == lb,
                onClick = { pounds = lb },
                label = { Text(stringResource(label)) },
                modifier = Modifier.heightIn(min = 48.dp).testTag(if (lb) "parity_unit_lb" else "parity_unit_kg"),
            )
        }
    }
    val summary = weightSummary(readings)
    if (summary == null) {
        Text(stringResource(R.string.health_weight_none), style = MaterialTheme.typography.bodyLarge)
    } else {
        Text(fmt(summary.kg), style = MaterialTheme.typography.displaySmall, modifier = Modifier.testTag("parity_weight_value"))
        Text(formatDateTime(summary.at, summary.zone, locale), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.parity_weight_source, originLabel(summary.origin)), style = MaterialTheme.typography.bodyMedium)
        val delta = summary.deltaKg
        Text(
            when {
                delta == null -> stringResource(R.string.health_weight_first)
                kgChangeIsFlat(delta) -> stringResource(R.string.health_weight_flat)
                else -> stringResource(
                    R.string.parity_weight_delta,
                    (if (delta > 0) "+" else "−") + oneDecimal(kgToUnit(abs(delta), pounds), locale) + " " + unit,
                )
            },
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            summary.bmi?.let { stringResource(R.string.health_weight_bmi, oneDecimal(it, locale)) } ?: stringResource(R.string.parity_weight_bmi_missing),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
    val suggested = suggestedWeightKg(readings)
    Text(
        suggested?.let { stringResource(R.string.parity_weight_suggested, fmt(it)) } ?: stringResource(R.string.parity_weight_suggested_missing),
        style = MaterialTheme.typography.bodyLarge,
    )
    OutlinedButton(onClick = { showAll = !showAll }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("parity_weight_all")) {
        Text(stringResource(R.string.parity_weight_all))
    }
    if (showAll) {
        val rows = weightRows(readings)
        if (rows.isEmpty()) Text(stringResource(R.string.health_weight_none))
        rows.forEach { r ->
            Text(
                stringResource(
                    R.string.parity_weight_row,
                    formatDateTime(r.at, r.zone, locale),
                    fmt(r.values.getValue(dev.mifitrea.domain.scale.ScaleMetric.WEIGHT)),
                    originLabel(r.origin),
                ),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics(mergeDescendants = true) {},
            )
        }
    }
    OutlinedButton(onClick = onAdd, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("parity_weight_add")) {
        Text(stringResource(R.string.parity_weight_add))
    }
    Text(stringResource(R.string.parity_weight_add_note), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun originLabel(origin: ScaleOrigin): String = stringResource(
    when (origin) {
        ScaleOrigin.DEVICE -> R.string.health_weight_origin_device
        ScaleOrigin.MANUAL -> R.string.health_weight_origin_manual
        ScaleOrigin.IMPORTED -> R.string.health_weight_origin_imported
        ScaleOrigin.DEMO -> R.string.health_weight_origin_demo
    },
)

// ---- F58 and F60: sections appended to the existing sleep and heart pages ----

@Composable
internal fun ParitySleepEfficiency(data: HealthData, locale: Locale) {
    val rows = sleepEfficiencies(data.sleep).takeLast(7)
    Text(stringResource(R.string.parity_sleep_eff_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
    if (rows.isEmpty()) {
        Text(stringResource(R.string.parity_sleep_eff_none), modifier = Modifier.testTag("parity_sleep_eff_none"))
        return
    }
    Text(
        stringResource(R.string.parity_sleep_eff_avg, rows.size, rows.map { it.percent }.average().roundToInt()),
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.testTag("parity_sleep_eff_avg"),
    )
    val lines = rows.map { stringResource(R.string.parity_sleep_eff_line, formatDate(it.day, locale), it.percent, it.awakenings) }
    DayBars(rows.map { it.day }, rows.map { it.percent.toDouble() }, lines.joinToString(". "), locale)
    ChartDetails(lines)
    if (data.sleep.none { it.latency != null }) Text(stringResource(R.string.parity_sleep_latency_na), style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(R.string.parity_sleep_eff_note), style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun ParityHeartZones(data: HealthData, profileMax: Int?, locale: Locale) {
    var chosen by rememberSaveable { mutableStateOf<Int?>(null) }
    val max = chosen ?: profileMax
    val points = latestDayPoints(data.heartRate, data.zone)
    Text(stringResource(R.string.parity_zones_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
    if (points.isEmpty()) {
        Text(stringResource(R.string.parity_zones_no_points))
        return
    }
    lowestReading(points)?.let { Text(stringResource(R.string.parity_zones_resting, it), style = MaterialTheme.typography.bodyLarge) }
    if (max == null) {
        Text(stringResource(R.string.parity_zones_max_none), modifier = Modifier.testTag("parity_zones_max_none"))
        OutlinedButton(onClick = { chosen = 180 }, modifier = Modifier.heightIn(min = 48.dp).testTag("parity_zones_set")) {
            Text(stringResource(R.string.parity_zones_set))
        }
        return
    }
    Text(stringResource(R.string.parity_zones_max, max), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("parity_zones_max"))
    if (chosen != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { chosen = (max - 5).coerceAtLeast(100) }, modifier = Modifier.heightIn(min = 48.dp).testTag("parity_zones_less")) {
                Text("−5", modifier = Modifier.semanticsLabel(stringResource(R.string.parity_zones_less)))
            }
            OutlinedButton(onClick = { chosen = (max + 5).coerceAtMost(230) }, modifier = Modifier.heightIn(min = 48.dp).testTag("parity_zones_more")) {
                Text("+5", modifier = Modifier.semanticsLabel(stringResource(R.string.parity_zones_more)))
            }
        }
    }
    val times = zoneTimes(points, max) ?: return
    val lines = buildList {
        add(stringResource(R.string.parity_zone_below, formatDuration(times.below)))
        times.zones.forEachIndexed { i, d ->
            val low = ZONE_LOWER_PERCENT[i]
            val high = ZONE_LOWER_PERCENT.getOrNull(i + 1) ?: 100
            add(stringResource(R.string.parity_zone_line, i + 1, low, high, formatDuration(d)))
        }
    }
    lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
    Text(stringResource(R.string.parity_zones_note), style = MaterialTheme.typography.bodySmall)
}
