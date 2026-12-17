package dev.mifitrea.ui.workouts

import dev.mifitrea.domain.Sport
import dev.mifitrea.domain.WorkoutSession
import java.time.Duration
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * History by period (F11–F13). Only canonical sessions count, each one in the local day of its
 * start. A missing figure stays missing: it never adds as zero.
 */

/** Sum of the [known] figures out of [count] sessions. [value] is null when none is known. */
internal data class PartialTotal<T : Any>(val value: T?, val known: Int, val count: Int) {
    /** There is a sum, but it leaves some sessions out. */
    val incomplete: Boolean get() = known in 1 until count
}

internal data class SportShare(
    val sport: Sport,
    val count: Int,
    val activeDuration: PartialTotal<Duration>,
)

internal data class PeriodSummary(
    val count: Int,
    val activeDuration: PartialTotal<Duration>,
    val distanceM: PartialTotal<Double>,
    val activeKcal: PartialTotal<Double>,
    /** Most frequent sport first. */
    val bySport: List<SportShare>,
)

internal data class DayActivity(
    val date: LocalDate,
    val count: Int,
    val activeDuration: PartialTotal<Duration>,
)

internal val WorkoutSession.localMonth: YearMonth get() = YearMonth.from(localDay())

/** Canonical sessions of [sport] in [month], newest first. Null means all of them. */
internal fun sessionsIn(
    sessions: List<WorkoutSession>,
    sport: Sport?,
    month: YearMonth?,
): List<WorkoutSession> =
    canonicalHistory(sessions).filter {
        (sport == null || it.sport == sport) && (month == null || it.localMonth == month)
    }

internal fun latestMonth(sessions: List<WorkoutSession>, sport: Sport?): YearMonth? =
    sessionsIn(sessions, sport, null).maxOfOrNull { it.localMonth }

private fun <T : Any> partialSum(
    sessions: List<WorkoutSession>,
    figure: (WorkoutSession) -> T?,
    plus: (T, T) -> T,
): PartialTotal<T> {
    val known = sessions.mapNotNull(figure)
    return PartialTotal(known.reduceOrNull(plus), known.size, sessions.size)
}

private fun activeTime(sessions: List<WorkoutSession>): PartialTotal<Duration> =
    partialSum(sessions, { it.activeDuration }) { a, b -> a + b }

internal fun summarize(sessions: List<WorkoutSession>): PeriodSummary {
    val counted = canonicalHistory(sessions)
    return PeriodSummary(
        count = counted.size,
        activeDuration = activeTime(counted),
        distanceM = partialSum(counted, { it.totals.distanceM }) { a, b -> a + b },
        activeKcal = partialSum(counted, { it.totals.energy.activeKcal }) { a, b -> a + b },
        bySport = counted.groupBy { it.sport }
            .map { (sport, list) -> SportShare(sport, list.size, activeTime(list)) }
            .sortedWith(compareByDescending<SportShare> { it.count }.thenBy { it.sport }),
    )
}

/** Every day of [month], including those without sessions. */
internal fun dailyActivity(sessions: List<WorkoutSession>, month: YearMonth): List<DayActivity> {
    val byDay = sessionsIn(sessions, null, month).groupBy { it.localDay() }
    return (1..month.lengthOfMonth()).map { number ->
        val date = month.atDay(number)
        val list = byDay[date].orEmpty()
        DayActivity(date, list.size, activeTime(list))
    }
}

internal fun formatMonth(month: YearMonth, locale: Locale): String =
    DateTimeFormatter.ofPattern("LLLL yyyy", locale)
        .format(month)
        .replaceFirstChar { it.titlecase(locale) }
