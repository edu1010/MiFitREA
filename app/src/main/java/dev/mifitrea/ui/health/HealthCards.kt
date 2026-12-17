package dev.mifitrea.ui.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mifitrea.R
import dev.mifitrea.domain.WorkoutSession
import dev.mifitrea.domain.scale.ScaleOrigin
import dev.mifitrea.ui.workouts.formatDate
import dev.mifitrea.ui.workouts.formatDateTime
import dev.mifitrea.ui.workouts.formatDuration
import dev.mifitrea.ui.workouts.formatTime
import dev.mifitrea.ui.workouts.formatWhole
import dev.mifitrea.ui.workouts.sportName
import java.text.NumberFormat
import java.time.Duration
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun oneDecimal(value: Double, locale: Locale): String =
    NumberFormat.getNumberInstance(locale).apply { minimumFractionDigits = 1; maximumFractionDigits = 1 }.format(value)

/** At most [max] points, evenly spread, for the text version of a chart. */
internal fun <T> spread(items: List<T>, max: Int): List<T> =
    if (items.size <= max) items else List(max) { items[it * (items.size - 1) / (max - 1)] }

@Composable
private fun updatedText(data: HealthData, locale: Locale): String? =
    data.updatedAt?.let { stringResource(R.string.health_updated, formatDateTime(it, data.zone, locale)) }

@Composable
private fun ringLine(label: Int, value: Double?, goal: Int, unit: Int?, locale: Locale): String {
    val unitText = unit?.let { stringResource(it) }.orEmpty()
    return if (value == null) {
        stringResource(R.string.health_ring_missing, stringResource(label), formatWhole(goal.toDouble(), locale), unitText).trim()
    } else {
        stringResource(R.string.health_ring_value, stringResource(label), formatWhole(value, locale), formatWhole(goal.toDouble(), locale), unitText).trim()
    }
}

@Composable
private fun activityLines(day: DayActivity, goals: HealthGoals, locale: Locale): List<String> = listOf(
    ringLine(R.string.health_steps, day.steps?.toDouble(), goals.steps, null, locale),
    ringLine(R.string.health_active_minutes, day.activeMinutes?.toDouble(), goals.activeMinutes, R.string.health_unit_minutes, locale),
    ringLine(R.string.health_active_kcal, day.activeKcal, goals.activeKcal, R.string.health_unit_kcal, locale),
)

private fun ringsOf(day: DayActivity, goals: HealthGoals) = listOf(
    ringProgress(day.steps?.toDouble(), goals.steps.toDouble()),
    ringProgress(day.activeMinutes?.toDouble(), goals.activeMinutes.toDouble()),
    ringProgress(day.activeKcal, goals.activeKcal.toDouble()),
)

@Composable
internal fun ActivityCard(data: HealthData?, goals: HealthGoals, locale: Locale, onOpen: () -> Unit) {
    val day = data?.let { latestActivity(it.activity) }
    HealthCardFrame(cardTitle(HealthCard.ACTIVITY), onClick = if (day != null) onOpen else null) {
        if (data == null || day == null) {
            PendingText()
            return@HealthCardFrame
        }
        val lines = activityLines(day, goals, locale)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            ActivityRings(ringsOf(day, goals), lines.joinToString(". "))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        }
        Text(stringResource(R.string.health_activity_day, formatDate(day.day, locale)), style = MaterialTheme.typography.bodySmall)
        updatedText(data, locale)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
internal fun WeightCard(summary: WeightSummary?, locale: Locale, onOpen: () -> Unit) {
    HealthCardFrame(cardTitle(HealthCard.WEIGHT)) {
        if (summary == null) {
            Text(stringResource(R.string.health_weight_none), style = MaterialTheme.typography.bodyMedium)
        } else {
            val origin = stringResource(
                when (summary.origin) {
                    ScaleOrigin.DEVICE -> R.string.health_weight_origin_device
                    ScaleOrigin.MANUAL -> R.string.health_weight_origin_manual
                    ScaleOrigin.IMPORTED -> R.string.health_weight_origin_imported
                    ScaleOrigin.DEMO -> R.string.health_weight_origin_demo
                },
            )
            Text(
                stringResource(R.string.health_weight_latest, oneDecimal(summary.kg, locale), formatDateTime(summary.at, summary.zone, locale)),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(origin, style = MaterialTheme.typography.labelMedium)
            val delta = summary.deltaKg
            Text(
                when {
                    delta == null -> stringResource(R.string.health_weight_first)
                    kgChangeIsFlat(delta) -> stringResource(R.string.health_weight_flat)
                    else -> stringResource(R.string.health_weight_delta, (if (delta > 0) "+" else "−") + oneDecimal(abs(delta), locale))
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            summary.bmi?.let { Text(stringResource(R.string.health_weight_bmi, oneDecimal(it, locale)), style = MaterialTheme.typography.bodyMedium) }
        }
        OutlinedButton(onClick = onOpen, modifier = Modifier.testTag("health_open_weight")) { Text(stringResource(R.string.health_weight_open)) }
    }
}

@Composable
internal fun WorkoutsCard(sessions: List<WorkoutSession>, today: LocalDate, locale: Locale, onOpen: () -> Unit) {
    val digest = workoutsDigest(sessions, today)
    HealthCardFrame(cardTitle(HealthCard.WORKOUTS)) {
        Text(
            if (digest.count == 0) stringResource(R.string.health_workouts_none) else stringResource(R.string.health_workouts_count, digest.count),
            style = MaterialTheme.typography.titleMedium,
        )
        digest.latest?.let {
            Text(
                stringResource(R.string.health_workouts_latest, sportName(it.sport), formatDateTime(it.interval.start, it.zone, locale)),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (digest.count > 0) {
            val missing = stringResource(R.string.health_missing)
            Text(
                stringResource(
                    R.string.health_workouts_totals,
                    digest.activeSeconds?.let { formatDuration(Duration.ofSeconds(it)) } ?: missing,
                    digest.activeKcal?.let { formatWhole(it, locale) + " " + stringResource(R.string.health_unit_kcal) } ?: missing,
                    digest.steps?.let { formatWhole(it.toDouble(), locale) } ?: missing,
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(stringResource(R.string.health_workouts_note), style = MaterialTheme.typography.bodySmall)
        }
        OutlinedButton(onClick = onOpen, modifier = Modifier.testTag("health_open_workouts")) { Text(stringResource(R.string.health_workouts_open)) }
    }
}

@Composable
private fun sleepDescription(night: SleepNight, summary: SleepSummary): String =
    SleepStage.entries.map { st ->
        stringResource(R.string.health_sleep_stage_line, stageName(st), formatDuration(summary.perStage.getValue(st)), stagePercents(summary)[st] ?: 0)
    }.joinToString(". ")

@Composable
internal fun SleepCard(data: HealthData?, locale: Locale, onOpen: () -> Unit) {
    val night = data?.sleep?.maxByOrNull { it.day }
    HealthCardFrame(cardTitle(HealthCard.SLEEP), onClick = if (night != null) onOpen else null) {
        if (data == null || night == null) { PendingText(); return@HealthCardFrame }
        val summary = sleepSummary(night)
        Text(stringResource(R.string.health_sleep_asleep, formatDuration(summary.asleep)), style = MaterialTheme.typography.titleLarge)
        Text(
            night.score?.let { stringResource(R.string.health_sleep_score, it) } ?: stringResource(R.string.health_sleep_no_score),
            style = MaterialTheme.typography.bodyMedium,
        )
        StageBar(summary, sleepDescription(night, summary))
        Text(stringResource(R.string.health_sleep_night, formatDate(night.day, locale)), style = MaterialTheme.typography.bodySmall)
        updatedText(data, locale)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
internal fun HeartCard(data: HealthData?, locale: Locale, onOpen: () -> Unit) {
    val points = data?.let { latestDayPoints(it.heartRate, it.zone) }.orEmpty()
    val stats = seriesStats(points)
    HealthCardFrame(cardTitle(HealthCard.HEART_RATE), onClick = if (stats != null) onOpen else null) {
        if (data == null || stats == null) { PendingText(); return@HealthCardFrame }
        val last = stringResource(R.string.health_hr_last, stats.last.value.roundToInt())
        Text(last, style = MaterialTheme.typography.titleLarge)
        TimeLine(points, 40.0, 200.0, last, maxGapSeconds = 1800)
        Text(stringResource(R.string.health_updated, formatTime(stats.last.time, data.zone, locale)), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun Spo2Card(data: HealthData?, locale: Locale, onOpen: () -> Unit) {
    val points = data?.let { latestDayPoints(it.spo2, it.zone) }.orEmpty()
    val stats = seriesStats(points)
    HealthCardFrame(cardTitle(HealthCard.SPO2), onClick = if (stats != null) onOpen else null) {
        if (data == null || stats == null) { PendingText(); return@HealthCardFrame }
        val last = stringResource(R.string.health_spo2_last, formatWhole(stats.last.value, locale))
        Text(last, style = MaterialTheme.typography.titleLarge)
        TimeLine(points, 80.0, 100.0, last)
        Text(stringResource(R.string.health_updated, formatTime(stats.last.time, data.zone, locale)), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun StressCard(data: HealthData?, locale: Locale, onOpen: () -> Unit) {
    val points = data?.let { latestDayPoints(it.stress, it.zone) }.orEmpty()
    val stats = seriesStats(points)
    HealthCardFrame(cardTitle(HealthCard.STRESS), onClick = if (stats != null) onOpen else null) {
        if (data == null || stats == null) { PendingText(); return@HealthCardFrame }
        val last = stringResource(R.string.health_stress_last, stats.last.value.roundToInt(), stressName(stressBand(stats.last.value)))
        Text(last, style = MaterialTheme.typography.titleLarge)
        TimeLine(points, 0.0, 100.0, last)
        Text(stringResource(R.string.health_updated, formatTime(stats.last.time, data.zone, locale)), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun VitalityCard(data: HealthData?, today: LocalDate, onOpen: () -> Unit) {
    val total = data?.let { vitalityWeek(it.vitality, today) }
    HealthCardFrame(cardTitle(HealthCard.VITALITY), onClick = if (total != null) onOpen else null) {
        if (total == null) PendingText()
        else Text(stringResource(R.string.health_vitality_week, total), style = MaterialTheme.typography.titleLarge)
    }
}

/** Goals reached over the week plus the controls to change them. */
@Composable
internal fun GoalsCard(data: HealthData?, goals: HealthGoals, onGoals: (HealthGoals) -> Unit, locale: Locale, editing: Boolean, onEditing: (Boolean) -> Unit) {
    HealthCardFrame(cardTitle(HealthCard.GOALS)) {
        val summary = data?.let { goalSummary(it.activity, goals) }
        Text(
            if (summary == null || summary.daysWithData == 0) stringResource(R.string.health_goals_reached_none)
            else stringResource(R.string.health_goals_reached, summary.allMet, summary.daysWithData),
            style = MaterialTheme.typography.bodyLarge,
        )
        val kcal = stringResource(R.string.health_unit_kcal)
        val min = stringResource(R.string.health_unit_minutes)
        val rows = listOf(
            Triple(R.string.health_steps, goals.steps, "") to { d: Int -> goals.copy(steps = (goals.steps + d * 500).coerceIn(GoalLimits.steps)) },
            Triple(R.string.health_active_minutes, goals.activeMinutes, min) to { d: Int -> goals.copy(activeMinutes = (goals.activeMinutes + d * 5).coerceIn(GoalLimits.minutes)) },
            Triple(R.string.health_active_kcal, goals.activeKcal, kcal) to { d: Int -> goals.copy(activeKcal = (goals.activeKcal + d * 25).coerceIn(GoalLimits.kcal)) },
        )
        rows.forEachIndexed { index, (info, change) ->
            val (label, value, unit) = info
            val name = stringResource(label)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.health_goals_value, name, formatWhole(value.toDouble(), locale), unit).trim(),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                if (editing) {
                    TextButton(onClick = { onGoals(change(-1)) }, modifier = Modifier.testTag("health_goal_less_$index")) { Text("−", modifier = Modifier.semanticsLabel(stringResource(R.string.health_goals_less, name))) }
                    TextButton(onClick = { onGoals(change(1)) }, modifier = Modifier.testTag("health_goal_more_$index")) { Text("+", modifier = Modifier.semanticsLabel(stringResource(R.string.health_goals_more, name))) }
                }
            }
        }
        OutlinedButton(onClick = { onEditing(!editing) }, modifier = Modifier.testTag("health_goals_edit")) {
            Text(stringResource(if (editing) R.string.health_goals_done else R.string.health_goals_edit))
        }
    }
}

@Composable
internal fun OrganizeButton(onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth().testTag("health_organize")) { Text(stringResource(R.string.health_organize)) }
}
