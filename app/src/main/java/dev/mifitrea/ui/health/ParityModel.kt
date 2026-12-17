package dev.mifitrea.ui.health

import dev.mifitrea.domain.scale.ScaleMetric
import dev.mifitrea.domain.scale.ScaleReading
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/*
 * Extra Health views (training load, VO2 max, period summary, heart zones, weight page).
 * Types and rules only, no Android: they run as plain JVM tests. A missing value is null or an empty
 * list, never zero. Nothing here reads a device.
 */

/** One day of training load as the provider reports it. Never computed from workouts here. */
data class TrainingLoadDay(val day: LocalDate, val load: Int) {
    init { require(load >= 0) }
}

/** One VO2 max reading, ml per kg per minute. */
data class Vo2Reading(val day: LocalDate, val mlKgMin: Double) {
    init { require(mlKgMin > 0) }
}

/**
 * Series that Health gets from sources other than [HealthData]. Every default is empty, so existing
 * calls keep working. [maxHeartRate] is the profile value; null means zones are not estimated.
 */
data class ParityHealthExtras(
    val origin: HealthOrigin = HealthOrigin.DEVICE,
    val trainingLoad: List<TrainingLoadDay> = emptyList(),
    val vo2: List<Vo2Reading> = emptyList(),
    val maxHeartRate: Int? = null,
    /** Free text of the provider, e.g. a device name. Shown as given, never invented. */
    val source: String? = null,
)

/** Invented series for the local demo mode. */
object ParityDemo {
    fun extras(today: LocalDate): ParityHealthExtras {
        val days = (27 downTo 0L).map { today.minusDays(it) }
        return ParityHealthExtras(
            origin = HealthOrigin.DEMO,
            // Some days have no value on purpose: missing is not zero.
            trainingLoad = days.filterIndexed { i, _ -> i % 5 != 3 }.mapIndexed { i, d -> TrainingLoadDay(d, 20 + (i * 17) % 70) },
            vo2 = days.filterIndexed { i, _ -> i % 4 == 0 }.mapIndexed { i, d -> Vo2Reading(d, 38.0 + i * 0.4) },
            maxHeartRate = 185,
            source = "DEMO",
        )
    }
}

// ---- Training load (F21) ----

internal enum class Trend { UP, DOWN, SAME }

internal data class LoadWeek(val total: Int, val recordedDays: Int, val previousTotal: Int?) {
    val trend: Trend? get() = previousTotal?.let { if (total > it) Trend.UP else if (total < it) Trend.DOWN else Trend.SAME }
}

/** Sum of the recorded days in the seven days ending at [today] against the seven before. Null with no day. */
internal fun loadWeek(days: List<TrainingLoadDay>, today: LocalDate): LoadWeek? {
    val current = days.filter { it.day in today.minusDays(6)..today }
    if (current.isEmpty()) return null
    val previous = days.filter { it.day in today.minusDays(13)..today.minusDays(7) }
    return LoadWeek(current.sumOf { it.load }, current.size, previous.takeIf { it.isNotEmpty() }?.sumOf { it.load })
}

// ---- VO2 max (F22) ----

internal data class Vo2View(val latest: Vo2Reading, val previous: Vo2Reading?, val change: Double?)

/** Latest reading, and the latest of the window before the current one of [periodDays] days. */
internal fun vo2View(readings: List<Vo2Reading>, today: LocalDate, periodDays: Int): Vo2View? {
    val sorted = readings.filter { !it.day.isAfter(today) }.sortedBy { it.day }
    val latest = sorted.lastOrNull() ?: return null
    val start = today.minusDays(periodDays - 1L)
    val current = sorted.lastOrNull { it.day >= start }
    val previous = sorted.lastOrNull { it.day in start.minusDays(periodDays.toLong())..start.minusDays(1) }
    val change = if (current != null && previous != null) current.mlKgMin - previous.mlKgMin else null
    return Vo2View(latest, previous, change)
}

// ---- Period summary (F62) ----

internal data class PeriodMetric(val current: Double?, val previous: Double?) {
    /** Percent against the previous period; null when either is missing or the previous is not positive. */
    val changePercent: Int? get() =
        if (current == null || previous == null || previous <= 0) null else (((current - previous) / previous) * 100).roundToInt()
}

internal data class PeriodSummary(
    val days: Int,
    val steps: PeriodMetric,
    val activeMinutes: PeriodMetric,
    val sleepMinutes: PeriodMetric,
    val vitality: PeriodMetric,
    /** Last weight of each window, kg. */
    val weightKg: PeriodMetric,
) {
    val hasAnything: Boolean get() = listOf(steps, activeMinutes, sleepMinutes, vitality, weightKg).any { it.current != null || it.previous != null }
}

internal fun periodSummary(data: HealthData?, readings: List<ScaleReading>, today: LocalDate, days: Int): PeriodSummary {
    val curFrom = today.minusDays(days - 1L)
    val prevFrom = curFrom.minusDays(days.toLong())
    val prevTo = curFrom.minusDays(1)
    fun avg(values: List<Double>): Double? = values.takeIf { it.isNotEmpty() }?.average()
    fun metric(of: (LocalDate) -> Double?): PeriodMetric {
        fun window(from: LocalDate, to: LocalDate) = avg(generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.mapNotNull(of).toList())
        return PeriodMetric(window(curFrom, today), window(prevFrom, prevTo))
    }
    val activity = data?.activity?.associateBy { it.day }.orEmpty()
    val sleep = data?.sleep?.associateBy { it.day }.orEmpty()
    val vitality = data?.vitality?.associateBy { it.day }.orEmpty()
    fun lastWeight(from: LocalDate, to: LocalDate): Double? = readings
        .filter { it.values[ScaleMetric.WEIGHT] != null && it.at.atZone(it.zone).toLocalDate() in from..to }
        .maxByOrNull { it.at }?.values?.get(ScaleMetric.WEIGHT)
    return PeriodSummary(
        days,
        metric { activity[it]?.steps?.toDouble() },
        metric { activity[it]?.activeMinutes?.toDouble() },
        metric { sleep[it]?.let { n -> sleepSummary(n).asleep.toMinutes().toDouble() } },
        metric { vitality[it]?.points?.toDouble() },
        PeriodMetric(lastWeight(curFrom, today), lastWeight(prevFrom, prevTo)),
    )
}

// ---- Heart zones (F60) ----

/** Zones as a share of the maximum: 1 = 50..60 %, … 5 = 90..100 %. Time under 50 % is [below]. */
internal data class ZoneTimes(val below: Duration, val zones: List<Duration>) {
    val total: Duration get() = zones.fold(below, Duration::plus)
}

internal val ZONE_LOWER_PERCENT = listOf(50, 60, 70, 80, 90)

/** Each reading counts until the next one, at most [capSeconds]; the last one counts [capSeconds] as well. */
internal fun zoneTimes(points: List<TimedValue>, maxHeartRate: Int, capSeconds: Long = 300): ZoneTimes? {
    if (points.isEmpty() || maxHeartRate <= 0) return null
    val sorted = points.sortedBy { it.time }
    var below = 0L
    val zones = LongArray(5)
    sorted.forEachIndexed { i, p ->
        val next = sorted.getOrNull(i + 1)
        val seconds = if (next == null) capSeconds else minOf(capSeconds, next.time.epochSecond - p.time.epochSecond)
        val percent = p.value / maxHeartRate * 100
        val zone = ZONE_LOWER_PERCENT.indexOfLast { percent >= it }
        if (zone < 0) below += seconds else zones[zone] += seconds
    }
    return ZoneTimes(Duration.ofSeconds(below), zones.map { Duration.ofSeconds(it) })
}

/** Lowest reading of the day; the exact resting rate is calculated by the band. */
internal fun lowestReading(points: List<TimedValue>): Int? = points.minOfOrNull { it.value }?.roundToInt()

// ---- Sleep efficiency (F58) ----

internal data class NightEfficiency(val day: LocalDate, val percent: Int, val awakenings: Int)

/** Nights with time in bed, oldest first. */
internal fun sleepEfficiencies(nights: List<SleepNight>): List<NightEfficiency> =
    nights.sortedBy { it.day }.mapNotNull { n ->
        val s = sleepSummary(n)
        s.efficiencyPercent?.let { NightEfficiency(n.day, it, s.awakenings) }
    }

// ---- Weight page (F51–F53) ----

internal fun kgToUnit(kg: Double, pounds: Boolean): Double = if (pounds) kg / dev.mifitrea.ui.scale.KG_PER_LB else kg

/** Readings with weight, newest first. */
internal fun weightRows(readings: List<ScaleReading>): List<ScaleReading> =
    readings.filter { it.values[ScaleMetric.WEIGHT] != null }.sortedByDescending { it.at }

internal fun suggestedWeightKg(readings: List<ScaleReading>): Double? =
    readings.filter { it.values[ScaleMetric.STANDARD_WEIGHT] != null }.maxByOrNull { it.at }?.values?.get(ScaleMetric.STANDARD_WEIGHT)

internal fun zoneOf(day: LocalDate, zone: ZoneId) = day.atStartOfDay(zone).toInstant()
