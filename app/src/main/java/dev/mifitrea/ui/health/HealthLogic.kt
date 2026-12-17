package dev.mifitrea.ui.health

import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.WorkoutSession
import dev.mifitrea.domain.scale.ScaleMetric
import dev.mifitrea.domain.scale.ScaleOrigin
import dev.mifitrea.domain.scale.ScaleReading
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

// Pure rules of the Health tab. No Android types, so they run as plain JVM tests.

/** Sessions and readings of one mode. Demo and real records are never mixed. */
internal fun sessionsFor(sessions: List<WorkoutSession>, demo: Boolean): List<WorkoutSession> =
    sessions.filter { it.isCanonical && (it.source.provenance == Provenance.DEMO) == demo }

internal fun readingsFor(readings: List<ScaleReading>, demo: Boolean): List<ScaleReading> =
    readings.filter { (it.origin == ScaleOrigin.DEMO) == demo }.sortedBy { it.at }

// ---- Workouts (what the sessions say, not the day totals) ----

internal data class WorkoutsDigest(
    val count: Int,
    val latest: WorkoutSession?,
    /** Sums over the sessions that declare the value; null when none does. */
    val activeSeconds: Long?,
    val activeKcal: Double?,
    val steps: Long?,
)

/** Sessions started in the seven local days ending at [today], inclusive. */
internal fun workoutsDigest(sessions: List<WorkoutSession>, today: LocalDate): WorkoutsDigest {
    val from = today.minusDays(6)
    val week = sessions.filter { it.isCanonical && it.localDay() in from..today }
    fun <T : Any> sumOrNull(values: List<T?>, add: (T, T) -> T): T? = values.filterNotNull().reduceOrNull(add)
    return WorkoutsDigest(
        count = week.size,
        latest = sessions.filter { it.isCanonical }.maxByOrNull { it.interval.start },
        activeSeconds = sumOrNull(week.map { it.activeDuration?.seconds }) { a, b -> a + b },
        activeKcal = sumOrNull(week.map { it.totals.energy.activeKcal }) { a, b -> a + b },
        steps = sumOrNull(week.map { it.totals.steps }) { a, b -> a + b },
    )
}

// ---- Weight ----

internal data class WeightSummary(
    val kg: Double,
    val at: Instant,
    val zone: ZoneId,
    val origin: ScaleOrigin,
    /** Difference with the reading before it; null when there is none or it lacks weight. */
    val deltaKg: Double?,
    val bmi: Double?,
)

internal fun weightSummary(readings: List<ScaleReading>): WeightSummary? {
    val withWeight = readings.filter { it.values[ScaleMetric.WEIGHT] != null }.sortedBy { it.at }
    val last = withWeight.lastOrNull() ?: return null
    val kg = last.values.getValue(ScaleMetric.WEIGHT)
    val previous = withWeight.getOrNull(withWeight.size - 2)?.values?.get(ScaleMetric.WEIGHT)
    return WeightSummary(kg, last.at, last.zone, last.origin, previous?.let { kg - it }, last.values[ScaleMetric.BMI])
}

// ---- Rings and goals ----

/** Progress 0..1 (capped), or null when the value is missing. A goal is never met by a missing value. */
internal fun ringProgress(value: Double?, goal: Double): Float? =
    value?.let { (it / goal).coerceIn(0.0, 1.0).toFloat() }

internal fun goalsReached(day: DayActivity, goals: HealthGoals): Int =
    listOf(
        day.steps?.let { it >= goals.steps },
        day.activeMinutes?.let { it >= goals.activeMinutes },
        day.activeKcal?.let { it >= goals.activeKcal },
    ).count { it == true }

/** Days with every goal met, out of the days that have all three values. */
internal data class GoalSummary(val allMet: Int, val daysWithData: Int)

internal fun goalSummary(days: List<DayActivity>, goals: HealthGoals): GoalSummary {
    val complete = days.filter { it.steps != null && it.activeMinutes != null && it.activeKcal != null }
    return GoalSummary(complete.count { goalsReached(it, goals) == 3 }, complete.size)
}

internal data class WeekComparison(val currentAvgSteps: Double, val previousAvgSteps: Double) {
    val changePercent: Int? get() = if (previousAvgSteps > 0) (((currentAvgSteps - previousAvgSteps) / previousAvgSteps) * 100).roundToInt() else null
}

/** Average steps per recorded day of the last seven days against the seven before. Null if either side has none. */
internal fun weekComparison(days: List<DayActivity>, today: LocalDate): WeekComparison? {
    fun avg(from: LocalDate, to: LocalDate): Double? =
        days.filter { it.day in from..to }.mapNotNull { it.steps }.takeIf { it.isNotEmpty() }?.average()
    val current = avg(today.minusDays(6), today) ?: return null
    val previous = avg(today.minusDays(13), today.minusDays(7)) ?: return null
    return WeekComparison(current, previous)
}

/** Latest day with data and whether it is today. */
internal fun latestActivity(days: List<DayActivity>): DayActivity? = days.maxByOrNull { it.day }

// ---- Sleep ----

internal data class SleepSummary(
    val inBed: Duration,
    val asleep: Duration,
    val perStage: Map<SleepStage, Duration>,
    val awakenings: Int,
    /** Asleep over in bed, percent. Null when no time in bed. */
    val efficiencyPercent: Int?,
)

internal fun sleepSummary(night: SleepNight): SleepSummary {
    val per = SleepStage.entries.associateWith { stage ->
        night.spans.filter { it.stage == stage }.fold(Duration.ZERO) { acc, s -> acc + s.duration }
    }
    val inBed = Duration.between(night.inBedStart, night.inBedEnd)
    val asleep = per.filterKeys { it != SleepStage.AWAKE }.values.fold(Duration.ZERO, Duration::plus)
    // An awake span at the very start or end is time in bed, not an awakening.
    val awakenings = night.spans.withIndex().count { (i, s) -> s.stage == SleepStage.AWAKE && i > 0 && i < night.spans.lastIndex }
    val efficiency = if (inBed.isZero) null else ((asleep.seconds * 100.0) / inBed.seconds).roundToInt().coerceAtMost(100)
    return SleepSummary(inBed, asleep, per, awakenings, efficiency)
}

/** Share of the recorded stages, percent. Empty when there is nothing recorded. */
internal fun stagePercents(summary: SleepSummary): Map<SleepStage, Int> {
    val total = summary.perStage.values.fold(Duration.ZERO, Duration::plus).seconds
    if (total == 0L) return emptyMap()
    return summary.perStage.mapValues { ((it.value.seconds * 100.0) / total).roundToInt() }
}

/** Spread of the fall-asleep time over the nights, in minutes (max − min); null with fewer than 3 nights. */
internal fun bedtimeSpreadMinutes(nights: List<SleepNight>): Int? {
    if (nights.size < 3) return null
    // Minutes after 18:00 local, so that nights around midnight stay together.
    val minutes = nights.map {
        val local = it.inBedStart.atZone(it.zone).toLocalTime()
        (local.hour * 60 + local.minute - 18 * 60).let { m -> if (m < 0) m + 24 * 60 else m }
    }
    return minutes.max() - minutes.min()
}

// ---- Series ----

internal data class SeriesStats(val min: Double, val max: Double, val avg: Double, val last: TimedValue)

internal fun seriesStats(points: List<TimedValue>): SeriesStats? {
    if (points.isEmpty()) return null
    val sorted = points.sortedBy { it.time }
    return SeriesStats(sorted.minOf { it.value }, sorted.maxOf { it.value }, sorted.map { it.value }.average(), sorted.last())
}

/** Only the latest local day of a timed series; older days belong to a later period selector. */
internal fun latestDayPoints(points: List<TimedValue>, zone: ZoneId): List<TimedValue> {
    val last = points.maxByOrNull { it.time } ?: return emptyList()
    val day = last.time.atZone(zone).toLocalDate()
    return points.filter { it.time.atZone(zone).toLocalDate() == day }.sortedBy { it.time }
}

enum class StressBand { RELAXED, NORMAL, MEDIUM, HIGH }

/** Provisional bands of this app (0..100). They are not taken from any provider. */
internal fun stressBand(value: Double): StressBand = when {
    value < 30 -> StressBand.RELAXED
    value < 60 -> StressBand.NORMAL
    value < 80 -> StressBand.MEDIUM
    else -> StressBand.HIGH
}

internal fun vitalityWeek(days: List<VitalityDay>, today: LocalDate): Int? =
    days.filter { it.day in today.minusDays(6)..today }.takeIf { it.isNotEmpty() }?.sumOf { it.points }

// ---- Card layout ----

enum class HealthCard { ACTIVITY, WEIGHT, WORKOUTS, SLEEP, HEART_RATE, SPO2, STRESS, VITALITY, GOALS }

/** Order and visibility of the cards. Always lists every card once. */
internal data class HealthLayout(val order: List<HealthCard> = HealthCard.entries, val hidden: Set<HealthCard> = emptySet()) {
    val visible: List<HealthCard> get() = order.filter { it !in hidden }

    fun move(card: HealthCard, by: Int): HealthLayout {
        val from = order.indexOf(card)
        val to = (from + by).coerceIn(0, order.lastIndex)
        if (from < 0 || from == to) return this
        val list = order.toMutableList().also { it.add(to, it.removeAt(from)) }
        return copy(order = list)
    }

    fun toggle(card: HealthCard): HealthLayout =
        copy(hidden = if (card in hidden) hidden - card else hidden + card)

    /** "ORDER;HIDDEN" with names separated by commas. */
    fun encode(): String = order.joinToString(",") { it.name } + ";" + hidden.joinToString(",") { it.name }

    companion object {
        /** Tolerant: unknown names are dropped and missing cards are appended, so an old save still works. */
        fun decode(text: String?): HealthLayout {
            if (text.isNullOrBlank()) return HealthLayout()
            val (orderPart, hiddenPart) = text.split(";").let { it.getOrElse(0) { "" } to it.getOrElse(1) { "" } }
            fun parse(s: String) = s.split(",").mapNotNull { n -> HealthCard.entries.firstOrNull { it.name == n } }
            val order = parse(orderPart).distinct().let { it + (HealthCard.entries - it.toSet()) }
            return HealthLayout(order, parse(hiddenPart).toSet())
        }
    }
}

internal fun kgChangeIsFlat(deltaKg: Double): Boolean = abs(deltaKg) < 0.05
