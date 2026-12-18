package dev.mifitrea.ui.workouts

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mifitrea.R
import dev.mifitrea.domain.SampleType
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.WorkoutSession
import dev.mifitrea.ui.charts.ChartTimeRange
import dev.mifitrea.ui.charts.clockStyle
import dev.mifitrea.ui.charts.formatClock
import java.text.NumberFormat
import java.time.Instant
import java.util.Locale
import kotlin.math.roundToLong

/** Private SharedPreferences of this app, kept out of backups. A rating never leaves the phone. */
internal class SharedEffortStore(context: Context) : EffortStore {
    private val prefs = context.applicationContext.getSharedPreferences("workout_effort", Context.MODE_PRIVATE)

    override fun get(key: SessionKey): Int? {
        val name = effortKey(key)
        return if (prefs.contains(name)) validEffort(prefs.getInt(name, -1)) else null
    }

    // commit() so the screen only shows a rating that really reached storage. The file is tiny.
    override fun put(key: SessionKey, value: Int?): Boolean {
        val name = effortKey(key)
        val edit = prefs.edit()
        val rating = validEffort(value)
        if (rating == null) edit.remove(name) else edit.putInt(name, rating)
        return edit.commit()
    }
}

@Composable
internal fun rememberEffortStore(): EffortStore {
    val app = LocalContext.current.applicationContext
    return remember(app) { SharedEffortStore(app) }
}

/**
 * Cadence, speed or pace, altitude, interruptions, the user's own effort rating and the metrics that this
 * source does not provide. Whatever the session does not record is said so, never filled in.
 */
@Composable
internal fun AdvancedWorkoutSection(session: WorkoutSession, store: EffortStore = rememberEffortStore()) {
    val pauses = remember(session) { documentedPauses(session) }
    val chartPauses = remember(pauses) { pauses.map { ChartTimeRange(it.start.toEpochMilli(), it.end.toEpochMilli()) } }
    val range = remember(session) {
        ChartTimeRange(session.interval.start.toEpochMilli(), session.interval.end.toEpochMilli())
    }
    CadenceCard(session, pauses, chartPauses, range)
    SpeedCard(session, pauses, chartPauses, range)
    if (session.series(SampleType.ALTITUDE)?.points?.isNotEmpty() == true) {
        AltitudeCard(session, pauses, chartPauses, range)
    }
    InterruptionsCard(session, range)
    EffortCard(session.key, store)
    MissingMetricsCard()
}

private fun formatDecimal(value: Double, locale: Locale): String =
    NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 1
        maximumFractionDigits = 1
    }.format(value)

@Composable
private fun UnknownPeriodNote(session: WorkoutSession, type: SampleType) {
    val series = session.series(type)
    if (series != null && series.nominalPeriod == null && series.points.size > 1) {
        Text(stringResource(R.string.workout_heart_rate_unknown_period), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun CadenceCard(
    session: WorkoutSession,
    pauses: List<dev.mifitrea.domain.TimeInterval>,
    chartPauses: List<ChartTimeRange>,
    range: ChartTimeRange,
) {
    val locale = currentLocale()
    val segments = remember(session) { valueSegments(session.series(SampleType.CADENCE), pauses, CADENCE_RANGE) }
    val spec = SeriesChartSpec(
        metricName = stringResource(R.string.advanced_cadence),
        axisLabel = stringResource(R.string.advanced_cadence_axis),
        emptyText = stringResource(R.string.advanced_cadence_empty),
        color = MaterialTheme.colorScheme.secondary,
        formatTick = { formatWhole(it, locale) },
        formatValue = { "${formatWhole(it, locale)} ${SampleType.CADENCE.unit}" },
        floorAtZero = true,
    )
    SectionCard(stringResource(R.string.advanced_section_cadence)) {
        SeriesChart(spec, segments, session.zone, range, chartPauses, Modifier.fillMaxWidth())
        UnknownPeriodNote(session, SampleType.CADENCE)
    }
}

@Composable
private fun SpeedCard(
    session: WorkoutSession,
    pauses: List<dev.mifitrea.domain.TimeInterval>,
    chartPauses: List<ChartTimeRange>,
    range: ChartTimeRange,
) {
    val locale = currentLocale()
    val view = speedViewFor(session.sport)
    val segments = remember(session) {
        val series = session.series(SampleType.SPEED)
        when (view) {
            SpeedView.PACE -> valueSegments(series, pauses, SPEED_RANGE) { paceSecondsPerKm(it) }
            SpeedView.KMH -> valueSegments(series, pauses, SPEED_RANGE) { kmPerHour(it) }
        }
    }
    val resources = LocalContext.current.resources
    val spec = when (view) {
        SpeedView.PACE -> SeriesChartSpec(
            metricName = stringResource(R.string.advanced_pace),
            axisLabel = stringResource(R.string.advanced_pace_axis),
            emptyText = stringResource(R.string.advanced_speed_empty),
            color = MaterialTheme.colorScheme.primary,
            formatTick = { formatPace(it.roundToLong()) },
            formatValue = { resources.getString(R.string.workout_pace_value, formatPace(it.roundToLong())) },
            faster = true,
            steps = PaceSteps,
        )
        SpeedView.KMH -> SeriesChartSpec(
            metricName = stringResource(R.string.advanced_speed),
            axisLabel = stringResource(R.string.advanced_speed_axis),
            emptyText = stringResource(R.string.advanced_speed_empty),
            color = MaterialTheme.colorScheme.primary,
            formatTick = { formatDecimal(it, locale) },
            formatValue = { resources.getString(R.string.advanced_unit_kmh, formatDecimal(it, locale)) },
            floorAtZero = true,
        )
    }
    SectionCard(
        stringResource(if (view == SpeedView.PACE) R.string.advanced_section_pace else R.string.advanced_section_speed),
    ) {
        SeriesChart(spec, segments, session.zone, range, chartPauses, Modifier.fillMaxWidth())
        UnknownPeriodNote(session, SampleType.SPEED)
        if (view == SpeedView.PACE && segments.isNotEmpty()) {
            Text(stringResource(R.string.advanced_pace_note), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun AltitudeCard(
    session: WorkoutSession,
    pauses: List<dev.mifitrea.domain.TimeInterval>,
    chartPauses: List<ChartTimeRange>,
    range: ChartTimeRange,
) {
    val locale = currentLocale()
    val resources = LocalContext.current.resources
    val segments = remember(session) { valueSegments(session.series(SampleType.ALTITUDE), pauses, ALTITUDE_RANGE) }
    val spec = SeriesChartSpec(
        metricName = stringResource(R.string.advanced_altitude),
        axisLabel = stringResource(R.string.advanced_altitude_axis),
        emptyText = stringResource(R.string.advanced_altitude_empty),
        color = MaterialTheme.colorScheme.tertiary,
        formatTick = { formatWhole(it, locale) },
        formatValue = { resources.getString(R.string.advanced_unit_m, formatWhole(it, locale)) },
        fill = true,
    )
    SectionCard(stringResource(R.string.advanced_section_altitude)) {
        SeriesChart(spec, segments, session.zone, range, chartPauses, Modifier.fillMaxWidth())
        UnknownPeriodNote(session, SampleType.ALTITUDE)
        Text(stringResource(R.string.advanced_altitude_note), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun seriesName(type: SampleType): String = stringResource(
    when (type) {
        SampleType.HEART_RATE -> R.string.advanced_series_heart_rate
        SampleType.CADENCE -> R.string.advanced_series_cadence
        SampleType.SPEED -> R.string.advanced_series_speed
        SampleType.STEPS_INTERVAL -> R.string.advanced_series_steps
        SampleType.ALTITUDE -> R.string.advanced_series_altitude
    },
)

@Composable
private fun InterruptionsCard(session: WorkoutSession, range: ChartTimeRange) {
    val interruptions = remember(session) { interruptionsOf(session) }
    val style = clockStyle(session.zone, session.interval.start, session.interval.end)
    val locale = currentLocale()
    val clock: (Instant) -> String = { formatClock(it, session.zone, locale, style) }
    SectionCard(stringResource(R.string.advanced_section_interruptions)) {
        if (!interruptions.pausesRecorded) {
            Text(stringResource(R.string.advanced_interruptions_unknown))
        }
        if (interruptions.isEmpty) {
            if (interruptions.pausesRecorded) Text(stringResource(R.string.advanced_interruptions_none))
            return@SectionCard
        }
        InterruptionTimeline(interruptions, range, Modifier.fillMaxWidth())
        val pauseCount = interruptions.pauses.size
        if (pauseCount > 0) {
            Text(
                pluralStringResource(
                    R.plurals.advanced_pauses_summary, pauseCount, pauseCount, formatDuration(interruptions.pausedTotal),
                ),
            )
        }
        val gapCount = interruptions.gaps.size
        if (gapCount > 0) {
            Text(pluralStringResource(R.plurals.advanced_gaps_summary, gapCount, gapCount))
        }
        val names = SampleType.entries.associateWith { seriesName(it) }
        val lines = interruptions.pauses.map {
            stringResource(R.string.workout_pause_line, clock(it.start), clock(it.end), formatDuration(it.duration))
        } + interruptions.gaps.map { gap ->
            stringResource(
                R.string.advanced_gap_line,
                clock(gap.interval.start),
                clock(gap.interval.end),
                formatDuration(gap.interval.duration),
                SampleType.entries.filter { it in gap.types }.joinToString(", ") { names.getValue(it) },
            )
        }
        AdvancedDetails(lines)
    }
}

/**
 * The user's own rating from 0 to 10, stored only on this phone and sent nowhere. A workout without a rating
 * shows none; 0 is a rating, not "unset".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EffortCard(key: SessionKey, store: EffortStore) {
    var rating by remember(key, store) { mutableStateOf(validEffort(store.get(key))) }
    var failed by remember(key, store) { mutableStateOf(false) }
    val levels = stringArrayResource(R.array.advanced_effort_levels)
    val descriptions = (EFFORT_MIN..EFFORT_MAX).map {
        stringResource(R.string.advanced_effort_option, it, EFFORT_MAX, levels[it])
    }
    fun choose(value: Int?) {
        if (store.put(key, value)) {
            rating = value
            failed = false
        } else {
            failed = true
        }
    }
    SectionCard(stringResource(R.string.advanced_section_effort)) {
        Text(stringResource(R.string.advanced_effort_intro), style = MaterialTheme.typography.bodyMedium)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (value in EFFORT_MIN..EFFORT_MAX) {
                FilterChip(
                    selected = rating == value,
                    onClick = { choose(value) },
                    label = { Text(value.toString()) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .widthIn(min = 48.dp)
                        .testTag("effort_$value")
                        .semantics { contentDescription = descriptions[value] },
                )
            }
        }
        val current = rating
        Text(
            text = if (current == null) {
                stringResource(R.string.advanced_effort_none)
            } else {
                stringResource(R.string.advanced_effort_value, current, EFFORT_MAX, levels[current])
            },
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("effort_value"),
        )
        if (failed) {
            Text(
                stringResource(R.string.advanced_effort_failed),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("effort_message"),
            )
        }
        TextButton(
            onClick = { choose(null) },
            enabled = rating != null,
            modifier = Modifier.heightIn(min = 48.dp).testTag("effort_clear"),
        ) {
            Text(stringResource(R.string.advanced_effort_clear))
        }
        Text(stringResource(R.string.advanced_effort_local), style = MaterialTheme.typography.bodySmall)
    }
}

/** These figures are not part of what the source delivers. They are never estimated or shown as zero. */
@Composable
private fun MissingMetricsCard() {
    SectionCard(stringResource(R.string.advanced_section_missing)) {
        Metric(stringResource(R.string.advanced_stride), null, Modifier.testTag("missing_stride"))
        Metric(stringResource(R.string.advanced_load), null, Modifier.testTag("missing_load"))
        Metric(stringResource(R.string.advanced_recovery), null, Modifier.testTag("missing_recovery"))
        Text(stringResource(R.string.advanced_missing_note), style = MaterialTheme.typography.bodySmall)
    }
}
