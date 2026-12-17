package dev.mifitrea.ui.workouts

import dev.mifitrea.domain.Pauses
import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.RouteOrigin
import dev.mifitrea.domain.RoutePoint
import dev.mifitrea.domain.SampleSeries
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.Sport
import dev.mifitrea.domain.TimeInterval
import dev.mifitrea.domain.WorkoutSession
import dev.mifitrea.domain.byLocalDay
import dev.mifitrea.ui.charts.ChartHeartRateSample
import dev.mifitrea.ui.charts.ChartHeartRateSegment
import dev.mifitrea.ui.charts.ChartRoutePoint
import dev.mifitrea.ui.charts.ChartRouteSegment
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Canonical sessions, newest first. */
internal fun canonicalHistory(sessions: List<WorkoutSession>): List<WorkoutSession> =
    sessions.filter { it.isCanonical }
        .sortedWith(
            compareByDescending<WorkoutSession> { it.interval.start }
                .thenBy { it.key.sourceId }
                .thenBy { it.key.externalId },
        )

internal fun sportsPresent(history: List<WorkoutSession>): List<Sport> =
    history.map { it.sport }.distinct().sorted()

/** History by local start day, newest day and session first. A null [sport] keeps everything. */
internal fun historyByDay(
    sessions: List<WorkoutSession>,
    sport: Sport?,
): List<Pair<LocalDate, List<WorkoutSession>>> =
    canonicalHistory(sessions)
        .filter { sport == null || it.sport == sport }
        .byLocalDay()
        .toList()
        .sortedByDescending { it.first }
        .map { (day, list) -> day to list.sortedByDescending { it.interval.start } }

/** Records from other sources that were matched to [key] and are not counted again. */
internal fun duplicatesOf(sessions: List<WorkoutSession>, key: SessionKey): List<WorkoutSession> =
    sessions.filter { it.duplicateOf == key }

internal fun documentedPauses(session: WorkoutSession): List<TimeInterval> =
    (session.pauses as? Pauses.Documented)?.intervals.orEmpty().sortedBy { it.start }

/**
 * Splits [items], already ordered by time, so that no line crosses a pause boundary or a gap
 * longer than [maxGap].
 */
internal fun <T> splitByPausesAndGaps(
    items: List<T>,
    pauses: List<TimeInterval>,
    maxGap: Duration?,
    time: (T) -> Instant,
): List<List<T>> {
    if (items.isEmpty()) return emptyList()
    val result = mutableListOf(mutableListOf(items.first()))
    for ((previous, next) in items.zipWithNext()) {
        val a = time(previous)
        val b = time(next)
        val changesPhase = pauses.indexOfFirst { a in it } != pauses.indexOfFirst { b in it }
        val skipsPause = pauses.any { it.start > a && it.end <= b }
        val gap = maxGap != null && Duration.between(a, b) > maxGap
        if (changesPhase || skipsPause || gap) result.add(mutableListOf())
        result.last().add(next)
    }
    return result
}

/**
 * Gaps follow the domain rule: more than two nominal periods without a sample. Without a nominal
 * period nobody can tell where the gaps are, so no two samples are joined.
 */
internal fun heartRateSegments(
    series: SampleSeries?,
    pauses: List<TimeInterval>,
): List<ChartHeartRateSegment> {
    if (series == null) return emptyList()
    val period = series.nominalPeriod
    val runs = if (period == null) {
        series.points.map { listOf(it) }
    } else {
        splitByPausesAndGaps(series.points, pauses, period.multipliedBy(2)) { it.time }
    }
    return runs.map { run ->
        ChartHeartRateSegment(
            run.map { ChartHeartRateSample(it.time.toEpochMilli(), it.value.roundToInt()) },
        )
    }
}

private val MinRouteGap = Duration.ofSeconds(30)
private val MaxRouteGap = Duration.ofMinutes(5)

/**
 * Routes declare no sampling period, so a gap is three times the median interval between points,
 * kept between 30 seconds and 5 minutes.
 */
internal fun routeGapLimit(points: List<RoutePoint>): Duration {
    val intervals = points.zipWithNext { a, b -> Duration.between(a.time, b.time) }.sorted()
    if (intervals.isEmpty()) return MaxRouteGap
    return intervals[intervals.size / 2].multipliedBy(3).coerceIn(MinRouteGap, MaxRouteGap)
}

internal fun routeSegments(
    points: List<RoutePoint>,
    pauses: List<TimeInterval>,
): List<ChartRouteSegment> =
    splitByPausesAndGaps(points, pauses, routeGapLimit(points)) { it.time }.map { run ->
        ChartRouteSegment(run.map { ChartRoutePoint(it.lat, it.lon, it.time.toEpochMilli()) })
    }

private val PaceSports = setOf(
    Sport.INDOOR_WALK,
    Sport.INDOOR_RUN,
    Sport.OUTDOOR_WALK,
    Sport.OUTDOOR_RUN,
)

internal val WorkoutSession.hasPace: Boolean get() = sport in PaceSports

/**
 * Average pace calculated as active time divided by recorded distance. Null when the sport has
 * no pace or either figure is missing; elapsed time is never used in place of active time.
 */
internal fun averagePaceSecondsPerKm(session: WorkoutSession): Long? {
    if (!session.hasPace) return null
    val meters = session.totals.distanceM ?: return null
    val active = session.activeDuration ?: return null
    if (!meters.isFinite() || meters <= 0.0) return null
    if (active.isZero || active.isNegative || active > session.elapsed) return null
    return (active.toMillis() / meters).roundToLong()
}

/** Whether the sessions on screen are invented: all of them or some of them; null if none. */
internal enum class DemoMark { ALL, SOME }

internal fun demoMark(shown: List<WorkoutSession>): DemoMark? {
    val demo = shown.count { it.source.provenance == Provenance.DEMO }
    return when (demo) {
        0 -> null
        shown.size -> DemoMark.ALL
        else -> DemoMark.SOME
    }
}

internal enum class RouteNote { SIMULATED, PHONE_GPS, DEVICE, IMPORTED }

/** A demo route is made up, whatever origin it declares. */
internal fun routeNote(provenance: Provenance, origin: RouteOrigin): RouteNote = when {
    provenance == Provenance.DEMO -> RouteNote.SIMULATED
    origin == RouteOrigin.PHONE_GPS -> RouteNote.PHONE_GPS
    origin == RouteOrigin.DEVICE -> RouteNote.DEVICE
    else -> RouteNote.IMPORTED
}
