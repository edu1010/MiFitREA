package dev.mifitrea.ui.scale

import dev.mifitrea.domain.scale.ScaleMetric
import dev.mifitrea.domain.scale.ScaleReading
import java.text.NumberFormat
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs

/*
 * Pure logic of the scale screens: units, formatting, periods, series and validation.
 * Stored values are always kg and percentages 0..100; units only change what is shown.
 */

internal enum class WeightUnit { KG, LB }

internal const val KG_PER_LB = 0.45359237

internal fun toKg(value: Double, unit: WeightUnit): Double = if (unit == WeightUnit.LB) value * KG_PER_LB else value

internal fun fromKg(kg: Double, unit: WeightUnit): Double = if (unit == WeightUnit.LB) kg / KG_PER_LB else kg

internal enum class Kind { MASS, SIGNED_MASS, PERCENT, BPM, KCAL, YEARS, INDEX, POINTS, LEVEL, RATIO, TEXT }

internal enum class Group { MAIN, COMPOSITION, OTHER, SUGGESTIONS }

internal data class MetricInfo(val metric: ScaleMetric, val kind: Kind, val group: Group)

private fun info(metric: ScaleMetric, kind: Kind, group: Group) = MetricInfo(metric, kind, group)

/** The 25 indicators of the report, in the order of its sections. */
internal val ReportMetrics: List<MetricInfo> = listOf(
    info(ScaleMetric.WEIGHT, Kind.MASS, Group.MAIN),
    info(ScaleMetric.SCORE, Kind.POINTS, Group.MAIN),
    info(ScaleMetric.BMI, Kind.INDEX, Group.MAIN),
    info(ScaleMetric.FAT_PERCENT, Kind.PERCENT, Group.MAIN),
    info(ScaleMetric.FAT_MASS, Kind.MASS, Group.MAIN),
    info(ScaleMetric.WATER_MASS, Kind.MASS, Group.COMPOSITION),
    info(ScaleMetric.WATER_PERCENT, Kind.PERCENT, Group.COMPOSITION),
    info(ScaleMetric.PROTEIN_MASS, Kind.MASS, Group.COMPOSITION),
    info(ScaleMetric.PROTEIN_PERCENT, Kind.PERCENT, Group.COMPOSITION),
    info(ScaleMetric.MUSCLE_MASS, Kind.MASS, Group.COMPOSITION),
    info(ScaleMetric.MUSCLE_PERCENT, Kind.PERCENT, Group.COMPOSITION),
    info(ScaleMetric.SKELETAL_MUSCLE, Kind.MASS, Group.COMPOSITION),
    info(ScaleMetric.BONE_MASS, Kind.MASS, Group.COMPOSITION),
    info(ScaleMetric.BONE_PERCENT, Kind.PERCENT, Group.COMPOSITION),
    info(ScaleMetric.LEAN_MASS, Kind.MASS, Group.COMPOSITION),
    info(ScaleMetric.VISCERAL_FAT, Kind.LEVEL, Group.OTHER),
    info(ScaleMetric.BMR, Kind.KCAL, Group.OTHER),
    info(ScaleMetric.WAIST_HIP_RATIO, Kind.RATIO, Group.OTHER),
    info(ScaleMetric.BODY_AGE, Kind.YEARS, Group.OTHER),
    info(ScaleMetric.HEART_RATE, Kind.BPM, Group.OTHER),
    info(ScaleMetric.BODY_TYPE, Kind.TEXT, Group.OTHER),
    info(ScaleMetric.STANDARD_WEIGHT, Kind.MASS, Group.SUGGESTIONS),
    info(ScaleMetric.WEIGHT_ADJUSTMENT, Kind.SIGNED_MASS, Group.SUGGESTIONS),
    info(ScaleMetric.MUSCLE_ADJUSTMENT, Kind.SIGNED_MASS, Group.SUGGESTIONS),
    info(ScaleMetric.FAT_ADJUSTMENT, Kind.SIGNED_MASS, Group.SUGGESTIONS),
)

internal val ScaleMetric.info: MetricInfo get() = ReportMetrics.first { it.metric == this }

/** Indicators that can be drawn over time (everything but the body type text). */
internal val TrendMetrics: List<ScaleMetric> =
    ReportMetrics.map { it.metric }.filter { it != ScaleMetric.BODY_TYPE }

/** The raw text of a number for [metric]; the unit is added by the caller. */
internal fun formatNumber(
    metric: ScaleMetric,
    value: Double,
    unit: WeightUnit,
    locale: Locale,
    signed: Boolean = metric.info.kind == Kind.SIGNED_MASS,
): String {
    val kind = metric.info.kind
    val shown = if (kind == Kind.MASS || kind == Kind.SIGNED_MASS) fromKg(value, unit) else value
    val format = NumberFormat.getNumberInstance(locale)
    when (kind) {
        Kind.MASS, Kind.SIGNED_MASS, Kind.PERCENT, Kind.INDEX -> {
            format.minimumFractionDigits = 1
            format.maximumFractionDigits = 1
        }
        Kind.RATIO -> {
            format.minimumFractionDigits = 2
            format.maximumFractionDigits = 2
        }
        Kind.LEVEL -> {
            format.minimumFractionDigits = 0
            format.maximumFractionDigits = 1
        }
        else -> {
            format.minimumFractionDigits = 0
            format.maximumFractionDigits = 0
        }
    }
    val text = format.format(shown)
    // A plus sign only in front of a number that does not round to zero (changes and adjustments).
    return if (signed && shown >= 0.05) "+$text" else text
}

// ---- Weight classification by BMI (adults) ----

internal enum class BmiBand { LOW, NORMAL, OVERWEIGHT, OBESE }

internal val BmiLimits = listOf(18.5, 25.0, 30.0)

internal fun bmiBand(bmi: Double): BmiBand = when {
    bmi < BmiLimits[0] -> BmiBand.LOW
    bmi < BmiLimits[1] -> BmiBand.NORMAL
    bmi < BmiLimits[2] -> BmiBand.OVERWEIGHT
    else -> BmiBand.OBESE
}

/** Position of [bmi] on a bar from 15 to 40, clamped. */
internal fun bmiPosition(bmi: Double): Float = ((bmi - 15.0) / 25.0).coerceIn(0.0, 1.0).toFloat()

// ---- Periods ----

internal enum class Period { DAY, WEEK, MONTH }

internal fun periodRange(period: Period, anchor: LocalDate): ClosedRange<LocalDate> = when (period) {
    Period.DAY -> anchor..anchor
    Period.WEEK -> anchor.minusDays(6)..anchor
    Period.MONTH -> YearMonth.from(anchor).let { it.atDay(1)..it.atEndOfMonth() }
}

internal fun shiftAnchor(period: Period, anchor: LocalDate, steps: Int): LocalDate = when (period) {
    Period.DAY -> anchor.plusDays(steps.toLong())
    Period.WEEK -> anchor.plusDays(7L * steps)
    Period.MONTH -> YearMonth.from(anchor).plusMonths(steps.toLong()).atEndOfMonth()
}

internal val ScaleReading.localDate: LocalDate get() = at.atZone(zone).toLocalDate()

internal fun readingsIn(readings: List<ScaleReading>, range: ClosedRange<LocalDate>): List<ScaleReading> =
    readings.filter { it.localDate in range }.sortedBy { it.at }

/** Instants where the horizontal axis starts and ends for [range] in [zone]. */
internal fun axisDomain(range: ClosedRange<LocalDate>, zone: ZoneId): Pair<Instant, Instant> =
    range.start.atStartOfDay(zone).toInstant() to range.endInclusive.plusDays(1).atStartOfDay(zone).toInstant()

/** Days with readings newest first, and the readings of each day newest first. */
internal fun groupByDay(readings: List<ScaleReading>): List<Pair<LocalDate, List<ScaleReading>>> =
    readings.groupBy { it.localDate }.toList()
        .sortedByDescending { it.first }
        .map { (day, list) -> day to list.sortedByDescending { it.at } }

// ---- Series ----

internal data class SeriesPoint(val reading: ScaleReading, val value: Double) {
    val at: Instant get() = reading.at
}

internal fun series(readings: List<ScaleReading>, metric: ScaleMetric): List<SeriesPoint> =
    readings.sortedBy { it.at }.mapNotNull { r -> r.values[metric]?.let { SeriesPoint(r, it) } }

/** Lines never cross a gap longer than [maxGap]: missing days stay empty. */
internal val MaxLineGap: Duration = Duration.ofDays(3)

internal fun splitByGap(points: List<SeriesPoint>, maxGap: Duration = MaxLineGap): List<List<SeriesPoint>> {
    if (points.isEmpty()) return emptyList()
    val runs = mutableListOf(mutableListOf(points.first()))
    for ((a, b) in points.zipWithNext()) {
        if (Duration.between(a.at, b.at) > maxGap) runs.add(mutableListOf())
        runs.last().add(b)
    }
    return runs
}

internal fun fraction(at: Instant, from: Instant, to: Instant): Float {
    val span = Duration.between(from, to).toMillis()
    if (span <= 0) return 0.5f
    return (Duration.between(from, at).toMillis().toDouble() / span).toFloat().coerceIn(0f, 1f)
}

/** Index of the position in [xs] closest to [x]; the first one wins a tie. Null if empty. */
internal fun nearestIndex(xs: List<Float>, x: Float): Int? =
    xs.indices.minByOrNull { abs(xs[it] - x) }

internal data class ValueRange(val low: Double, val high: Double)

/** Axis bounds with a margin; a flat series gets a symmetric band so that it is not drawn on an edge. */
internal fun valueRange(values: List<Double>): ValueRange? {
    if (values.isEmpty()) return null
    val min = values.min()
    val max = values.max()
    if (min == max) {
        val pad = maxOf(abs(min) * 0.02, 0.5)
        return ValueRange(min - pad, max + pad)
    }
    val pad = (max - min) * 0.1
    return ValueRange(min - pad, max + pad)
}

internal data class Change(val first: SeriesPoint, val last: SeriesPoint) {
    val delta: Double get() = last.value - first.value
}

/** Change between the first and the last point; null with fewer than two points. */
internal fun change(points: List<SeriesPoint>): Change? =
    if (points.size < 2) null else Change(points.first(), points.last())

/** How many of the 25 indicators a reading carries. */
internal fun indicatorCount(reading: ScaleReading): Int =
    ReportMetrics.count { (it.metric == ScaleMetric.BODY_TYPE && reading.bodyType != null) || it.metric in reading.values }

// ---- Input validation ----

internal const val MinKg = 2.0
internal const val MaxKg = 300.0
internal const val MinCm = 50.0
internal const val MaxCm = 250.0

/** A number typed with a comma or a point as decimal mark; null when it is not one. */
internal fun parseDecimal(text: String): Double? {
    val clean = text.trim().replace(" ", "")
    if (clean.isEmpty() || (',' in clean && '.' in clean)) return null
    val normal = clean.replace(',', '.')
    if (!Regex("""\d+(\.\d+)?""").matches(normal)) return null
    return normal.toDoubleOrNull()?.takeIf { it.isFinite() }
}

internal enum class InputError { WEIGHT_EMPTY, WEIGHT_NOT_A_NUMBER, WEIGHT_RANGE, HEIGHT_NOT_A_NUMBER, HEIGHT_RANGE }

internal sealed interface ManualInput {
    data class Valid(val kg: Double, val heightCm: Double?) : ManualInput
    data class Invalid(val errors: Set<InputError>) : ManualInput
}

/** Validates a manual weighing: [weight] in [unit], optional [height] in centimetres. */
internal fun validateManual(weight: String, height: String, unit: WeightUnit): ManualInput {
    val errors = mutableSetOf<InputError>()
    var kg: Double? = null
    if (weight.isBlank()) {
        errors += InputError.WEIGHT_EMPTY
    } else {
        val value = parseDecimal(weight)
        if (value == null) {
            errors += InputError.WEIGHT_NOT_A_NUMBER
        } else {
            kg = toKg(value, unit)
            if (kg < MinKg || kg > MaxKg) errors += InputError.WEIGHT_RANGE
        }
    }
    var cm: Double? = null
    if (height.isNotBlank()) {
        cm = parseDecimal(height)
        if (cm == null) {
            errors += InputError.HEIGHT_NOT_A_NUMBER
        } else if (cm < MinCm || cm > MaxCm) {
            errors += InputError.HEIGHT_RANGE
        }
    }
    return if (errors.isEmpty()) ManualInput.Valid(kg!!, cm) else ManualInput.Invalid(errors)
}

/** Validates a target weight typed in [unit]; null when invalid. */
internal fun validateGoal(text: String, unit: WeightUnit): Double? {
    val kg = parseDecimal(text)?.let { toKg(it, unit) } ?: return null
    return kg.takeIf { it in MinKg..MaxKg }
}

// ---- Goal ----

internal data class GoalProgress(val remainingKg: Double, val fraction: Float, val reached: Boolean)

/** Progress from [startKg] to [goalKg], in either direction. */
internal fun goalProgress(startKg: Double, currentKg: Double, goalKg: Double): GoalProgress {
    val reached = (startKg >= goalKg && currentKg <= goalKg) || (startKg <= goalKg && currentKg >= goalKg)
    val span = startKg - goalKg
    val part = if (span == 0.0) 1.0 else ((startKg - currentKg) / span).coerceIn(0.0, 1.0)
    return GoalProgress(abs(currentKg - goalKg), part.toFloat(), reached)
}

// ---- Navigation ----

/** Routes as a stack kept in one string so that it survives recreation. */
internal object Routes {
    const val HOME = "home"
    const val REPORT = "report"
    const val METRIC = "metric"
    const val TRENDS = "trends"
    const val RECORDS = "records"
    const val MANUAL = "manual"
    const val GOAL = "goal"
    const val SETTINGS = "settings"
    const val GUIDE = "guide"

    fun push(stack: String, route: String): String = if (stack.substringAfterLast(',') == route) stack else "$stack,$route"

    fun pop(stack: String): String = if (',' in stack) stack.substringBeforeLast(',') else stack

    fun top(stack: String): String = stack.substringAfterLast(',')

    fun canPop(stack: String): Boolean = ',' in stack
}
