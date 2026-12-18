package dev.mifitrea.ui.workouts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mifitrea.R
import dev.mifitrea.domain.Completeness
import dev.mifitrea.domain.Lap
import dev.mifitrea.domain.Pauses
import dev.mifitrea.domain.SampleType
import dev.mifitrea.domain.WorkoutSession
import dev.mifitrea.ui.charts.ChartTimeRange
import dev.mifitrea.ui.charts.HeartRateChart
import dev.mifitrea.ui.charts.RouteTrace
import dev.mifitrea.ui.charts.clockStyle
import dev.mifitrea.ui.charts.formatClock
import dev.mifitrea.ui.charts.offsetText
import java.time.Instant
import java.time.ZoneOffset

@Composable
internal fun WorkoutDetail(
    session: WorkoutSession,
    duplicates: List<WorkoutSession>,
    modifier: Modifier = Modifier,
) {
    // Scroll position and expanded texts belong to one session.
    key(session.key) {
        Column(
            modifier = modifier
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = sportName(session.sport),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = sourceName(session.source),
                style = MaterialTheme.typography.labelLarge,
            )
            if (session.completeness == Completeness.PARTIAL) {
                Text(
                    text = stringResource(R.string.workout_partial_detail),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            WhenCard(session)
            TotalsCard(session)
            CalculatedCard(session)
            PausesCard(session)
            if (session.laps.isNotEmpty()) LapsCard(session)
            HeartRateCard(session)
            AdvancedWorkoutSection(session)
            RouteCard(session)
            OriginCard(session, duplicates)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MetricFlow(metrics: List<Pair<String, String?>>) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        metrics.forEach { (label, value) ->
            Metric(label, value, Modifier.widthIn(min = 120.dp))
        }
    }
}

/** Times of day within [session], with date or offset when they would be ambiguous. */
@Composable
private fun sessionClock(session: WorkoutSession): (Instant) -> String {
    val locale = currentLocale()
    val style = clockStyle(session.zone, session.interval.start, session.interval.end)
    return { formatClock(it, session.zone, locale, style) }
}

@Composable
private fun WhenCard(session: WorkoutSession) {
    val locale = currentLocale()
    val clock = sessionClock(session)
    val offsets = listOf(session.localStart().offset, session.localEnd().offset)
        .distinct()
        .joinToString(" → ", transform = ::offsetText)
    SectionCard(stringResource(R.string.workout_section_when)) {
        MetricFlow(
            listOf(
                stringResource(R.string.workout_date) to formatDate(session.localDay(), locale),
                stringResource(R.string.workout_start) to clock(session.interval.start),
                stringResource(R.string.workout_end) to clock(session.interval.end),
                stringResource(R.string.workout_zone) to
                    if (session.zone is ZoneOffset) offsets else "${session.zone.id} ($offsets)",
                stringResource(R.string.workout_elapsed) to formatDuration(session.elapsed),
                stringResource(R.string.workout_active) to
                    session.activeDuration?.let(::formatDuration),
            ),
        )
    }
}

@Composable
private fun TotalsCard(session: WorkoutSession) {
    val locale = currentLocale()
    val totals = session.totals
    val kcal: @Composable (Double?) -> String? = { value ->
        value?.let { stringResource(R.string.workout_kcal, formatWhole(it, locale)) }
    }
    val bpm: @Composable (Int?) -> String? = { value ->
        value?.let { stringResource(R.string.workout_bpm, it) }
    }
    val metrics = listOf(
        stringResource(R.string.workout_distance) to
            totals.distanceM?.let { formatDistance(it, locale) },
        stringResource(R.string.workout_steps) to
            totals.steps?.let { formatWhole(it.toDouble(), locale) },
        stringResource(R.string.workout_energy_active) to kcal(totals.energy.activeKcal),
        stringResource(R.string.workout_energy_total) to kcal(totals.energy.totalKcal),
        stringResource(R.string.workout_hr_average) to bpm(totals.avgHeartRate),
        stringResource(R.string.workout_hr_max) to bpm(totals.maxHeartRate),
    )
    SectionCard(stringResource(R.string.workout_section_totals)) {
        MetricFlow(metrics)
    }
}

/** Figures worked out by the app, kept apart from the ones the source recorded. */
@Composable
private fun CalculatedCard(session: WorkoutSession) {
    val pace = averagePaceSecondsPerKm(session) ?: return
    SectionCard(stringResource(R.string.workout_section_calculated)) {
        Metric(
            stringResource(R.string.workout_pace),
            stringResource(R.string.workout_pace_value, formatPace(pace)),
        )
        Text(
            text = stringResource(R.string.workout_pace_rule),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun PausesCard(session: WorkoutSession) {
    val clock = sessionClock(session)
    val pauses = documentedPauses(session)
    SectionCard(stringResource(R.string.workout_section_pauses)) {
        when {
            session.pauses is Pauses.Unknown -> Text(stringResource(R.string.workout_pauses_unknown))
            pauses.isEmpty() -> Text(stringResource(R.string.workout_pauses_none))
            else -> pauses.forEach {
                Text(
                    stringResource(
                        R.string.workout_pause_line,
                        clock(it.start),
                        clock(it.end),
                        formatDuration(it.duration),
                    ),
                )
            }
        }
    }
}

@Composable
private fun LapsCard(session: WorkoutSession) {
    SectionCard(stringResource(R.string.workout_section_laps)) {
        session.laps.sortedBy { it.index }.forEachIndexed { position, lap ->
            if (position > 0) HorizontalDivider()
            LapRow(session, lap)
        }
    }
}

@Composable
private fun LapRow(session: WorkoutSession, lap: Lap) {
    val locale = currentLocale()
    val clock = sessionClock(session)
    val details = listOfNotNull(
        lap.distanceM?.let { formatDistance(it, locale) },
        lap.energy.activeKcal?.let {
            stringResource(R.string.workout_lap_active_energy, formatWhole(it, locale))
        },
        lap.energy.totalKcal?.let {
            stringResource(R.string.workout_lap_total_energy, formatWhole(it, locale))
        },
        lap.avgHeartRate?.let { stringResource(R.string.workout_lap_heart_rate, it) },
    )
    Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
        Text(
            text = stringResource(R.string.workout_lap_title, lap.index),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            text = stringResource(
                R.string.workout_lap_time,
                clock(lap.interval.start),
                clock(lap.interval.end),
                formatDuration(lap.interval.duration),
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (details.isNotEmpty()) {
            Text(text = details.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun HeartRateCard(session: WorkoutSession) {
    val pauses = remember(session) { documentedPauses(session) }
    val segments = remember(session) {
        heartRateSegments(session.series(SampleType.HEART_RATE), pauses)
    }
    SectionCard(stringResource(R.string.workout_section_heart_rate)) {
        HeartRateChart(
            segments = segments,
            zoneId = session.zone,
            modifier = Modifier.fillMaxWidth(),
            sessionRange = ChartTimeRange(
                session.interval.start.toEpochMilli(),
                session.interval.end.toEpochMilli(),
            ),
            pauses = pauses.map {
                ChartTimeRange(it.start.toEpochMilli(), it.end.toEpochMilli())
            },
        )
        val series = session.series(SampleType.HEART_RATE)
        if (series != null && series.nominalPeriod == null && series.points.size > 1) {
            Text(
                text = stringResource(R.string.workout_heart_rate_unknown_period),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun RouteCard(session: WorkoutSession) {
    val segments = remember(session) {
        routeSegments(session.route?.points.orEmpty(), documentedPauses(session))
    }
    SectionCard(stringResource(R.string.workout_section_route)) {
        RouteTrace(
            segments = segments,
            zoneId = session.zone,
            modifier = Modifier.fillMaxWidth(),
            sessionRange = ChartTimeRange(
                session.interval.start.toEpochMilli(),
                session.interval.end.toEpochMilli(),
            ),
        )
        session.route?.let { route ->
            Text(
                text = stringResource(
                    when (routeNote(session.source.provenance, route.origin)) {
                        RouteNote.SIMULATED -> R.string.workout_route_demo
                        RouteNote.PHONE_GPS -> R.string.workout_route_phone
                        RouteNote.DEVICE -> R.string.workout_route_device
                        RouteNote.IMPORTED -> R.string.workout_route_imported
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun OriginCard(session: WorkoutSession, duplicates: List<WorkoutSession>) {
    SectionCard(stringResource(R.string.workout_section_origin)) {
        Text(sourceName(session.source))
        if (duplicates.isNotEmpty()) {
            Text(stringResource(R.string.workout_duplicates))
            duplicates.forEach { Text(sourceName(it.source)) }
        }
    }
}
