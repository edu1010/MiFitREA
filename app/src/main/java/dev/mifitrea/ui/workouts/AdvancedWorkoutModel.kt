package dev.mifitrea.ui.workouts

import dev.mifitrea.domain.Pauses
import dev.mifitrea.domain.SampleSeries
import dev.mifitrea.domain.SampleType
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.Sport
import dev.mifitrea.domain.TimeInterval
import dev.mifitrea.domain.WorkoutSession
import java.security.MessageDigest
import java.time.Duration
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/*
 * Cifras de las gráficas avanzadas del detalle. Solo se usan muestras registradas: una muestra fuera de rango
 * cuenta como ausente y corta la línea, y nada se interpola ni se estima.
 */

internal data class ValuePoint(val timeMillis: Long, val value: Double)

/** A run of contiguous samples; nothing is drawn between two segments. */
internal data class ValueSegment(val points: List<ValuePoint>)

/** Plausible ranges. A sample outside its range is treated as absent, not clamped. */
internal val CADENCE_RANGE = 0.0..300.0
internal val SPEED_RANGE = 0.0..70.0
internal val ALTITUDE_RANGE = -500.0..9000.0

/** Below this speed there is no meaningful pace (standing still): the point is left out. */
internal const val MIN_PACE_SPEED_MPS = 0.5

internal fun paceSecondsPerKm(speedMps: Double): Double? =
    if (speedMps >= MIN_PACE_SPEED_MPS) 1000.0 / speedMps else null

internal fun kmPerHour(speedMps: Double): Double = speedMps * 3.6

/** Walking and running are read as pace; every other sport as speed. */
internal enum class SpeedView { PACE, KMH }

internal fun speedViewFor(sport: Sport): SpeedView = if (sport.hasPace) SpeedView.PACE else SpeedView.KMH

private val Sport.hasPace: Boolean
    get() = this == Sport.INDOOR_WALK || this == Sport.INDOOR_RUN ||
        this == Sport.OUTDOOR_WALK || this == Sport.OUTDOOR_RUN

/**
 * Segments of one series. Pauses and gaps of more than two nominal periods split the line. Without a nominal
 * period nobody can tell where the gaps are, so no two samples are joined. [convert] may turn a sample into
 * another unit or reject it with null; rejected and out-of-range samples break the segment.
 */
internal fun valueSegments(
    series: SampleSeries?,
    pauses: List<TimeInterval>,
    plausible: ClosedFloatingPointRange<Double>,
    convert: (Double) -> Double? = { it },
): List<ValueSegment> {
    if (series == null || series.points.isEmpty()) return emptyList()
    val period = series.nominalPeriod
    val runs = if (period == null) {
        series.points.map { listOf(it) }
    } else {
        splitByPausesAndGaps(series.points, pauses, period.multipliedBy(2)) { it.time }
    }
    val result = mutableListOf<ValueSegment>()
    for (run in runs) {
        var current = mutableListOf<ValuePoint>()
        for (sample in run) {
            val shown = if (sample.value.isFinite() && sample.value in plausible) convert(sample.value) else null
            if (shown != null && shown.isFinite()) {
                current.add(ValuePoint(sample.time.toEpochMilli(), shown))
            } else if (current.isNotEmpty()) {
                result.add(ValueSegment(current))
                current = mutableListOf()
            }
        }
        if (current.isNotEmpty()) result.add(ValueSegment(current))
    }
    return result
}

internal data class SeriesStats(
    val startMillis: Long,
    val endMillis: Long,
    val min: Double,
    val max: Double,
    val count: Int,
)

internal fun seriesStats(segments: List<ValueSegment>): SeriesStats? {
    val points = segments.flatMap { it.points }
    if (points.isEmpty()) return null
    return SeriesStats(
        startMillis = points.minOf { it.timeMillis },
        endMillis = points.maxOf { it.timeMillis },
        min = points.minOf { it.value },
        max = points.maxOf { it.value },
        count = points.size,
    )
}

internal data class ValueAxis(val lower: Double, val upper: Double, val step: Double) {
    val ticks: List<Double>
        get() = (0..((upper - lower) / step).roundToInt()).map { lower + it * step }

    /** 0 at the bottom of the axis, 1 at the top. */
    fun fractionOf(value: Double): Float = ((value - lower) / (upper - lower)).toFloat()
}

private val DefaultSteps: List<Double> = (-2..6).flatMap { k ->
    listOf(1.0, 2.0, 2.5, 5.0).map { it * 10.0.pow(k) }
}.sorted()

/**
 * Round bounds that contain both values in at most [maxIntervals] intervals. [steps] restricts the
 * interval sizes (pace uses seconds); [floorAtZero] keeps the axis from crossing zero when the data does not.
 * A single value gets a margin so that the axis is never flat.
 */
internal fun niceAxis(
    minValue: Double,
    maxValue: Double,
    maxIntervals: Int = 4,
    steps: List<Double>? = null,
    floorAtZero: Boolean = false,
): ValueAxis {
    var low = minValue
    var high = maxValue
    if (high - low < 1e-9) {
        val pad = max(abs(low) * 0.05, 1.0)
        low -= pad
        high += pad
    }
    val candidates = steps ?: DefaultSteps
    val step = candidates.firstOrNull { ceil(high / it - 1e-9) - floor(low / it + 1e-9) <= maxIntervals }
        ?: candidates.last()
    var lower = floor(low / step + 1e-9) * step
    var upper = ceil(high / step - 1e-9) * step
    if (floorAtZero && minValue >= 0.0 && lower < 0.0) lower = 0.0
    if (upper <= lower) upper = lower + step
    return ValueAxis(lower, upper, step)
}

/** Interval sizes, in seconds per kilometer, that read well as minutes and seconds. */
internal val PaceSteps = listOf(5.0, 10.0, 15.0, 30.0, 60.0, 120.0, 300.0, 600.0)

// ---------- interruptions ----------

/** A stretch without samples in one or more series that no pause explains. */
internal data class DataGap(val interval: TimeInterval, val types: Set<SampleType>)

internal data class Interruptions(
    val pausesRecorded: Boolean,
    val pauses: List<TimeInterval>,
    val gaps: List<DataGap>,
) {
    val pausedTotal: Duration get() = pauses.fold(Duration.ZERO) { sum, pause -> sum + pause.duration }
    val isEmpty: Boolean get() = pauses.isEmpty() && gaps.isEmpty()
}

/**
 * Pauses as documented, plus gaps of more than two nominal periods without samples. A gap that a pause
 * accounts for is not reported: only the time outside pauses counts. Series without a nominal period
 * cannot show gaps, so they add none.
 */
internal fun interruptionsOf(session: WorkoutSession): Interruptions {
    val pauses = documentedPauses(session)
    val found = mutableMapOf<TimeInterval, MutableSet<SampleType>>()
    for (series in session.samples) {
        val period = series.nominalPeriod ?: continue
        for (gap in series.gaps()) {
            val covered = pauses.fold(Duration.ZERO) { sum, pause -> sum + gap.overlap(pause) }
            if (gap.duration - covered > period.multipliedBy(2)) {
                found.getOrPut(gap) { mutableSetOf() }.add(series.type)
            }
        }
    }
    val gaps = found.entries.sortedBy { it.key.start }.map { DataGap(it.key, it.value.toSet()) }
    return Interruptions(session.pauses !is Pauses.Unknown, pauses, gaps)
}

// ---------- perceived effort ----------

const val EFFORT_MIN = 0
const val EFFORT_MAX = 10

/** Only 0 to 10 is a rating. Anything else counts as no rating. */
internal fun validEffort(value: Int?): Int? = value?.takeIf { it in EFFORT_MIN..EFFORT_MAX }

/** Where the user's own rating of a workout is kept. [put] is true only when the change was stored. */
internal interface EffortStore {
    fun get(key: SessionKey): Int?

    /** A null [value] clears the rating. */
    fun put(key: SessionKey, value: Int?): Boolean
}

/**
 * Name under which a rating is stored. The identifiers of the workout never appear in clear in the file:
 * a hash of the key is used instead.
 */
internal fun effortKey(key: SessionKey): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest("${key.sourceId}\u0000${key.externalId}".toByteArray(Charsets.UTF_8))
    return "effort." + digest.take(16).joinToString("") { "%02x".format(Locale.ROOT, it) }
}
