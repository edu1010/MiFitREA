package dev.mifitrea.ui.charts

/** Figures taken from the recorded samples only; nothing is averaged or estimated. */
internal data class HeartRateStats(
    val startMillis: Long,
    val endMillis: Long,
    val minBpm: Int,
    val maxBpm: Int,
    val sampleCount: Int,
)

internal fun heartRateStats(segments: List<ChartHeartRateSegment>): HeartRateStats? {
    val samples = segments.flatMap { it.samples }
    if (samples.isEmpty()) return null
    return HeartRateStats(
        startMillis = samples.minOf { it.timeMillis },
        endMillis = samples.maxOf { it.timeMillis },
        minBpm = samples.minOf { it.bpm },
        maxBpm = samples.maxOf { it.bpm },
        sampleCount = samples.size,
    )
}

internal fun validRanges(ranges: List<ChartTimeRange>): List<ChartTimeRange> =
    ranges.filter { it.endMillis >= it.startMillis }.sortedBy { it.startMillis }

/** Horizontal domain: the session when known, widened so that no sample or pause is clipped. */
internal fun timeDomain(
    stats: HeartRateStats,
    sessionRange: ChartTimeRange?,
    pauses: List<ChartTimeRange>,
): ChartTimeRange {
    val ranges = validRanges(listOfNotNull(sessionRange) + pauses) +
        ChartTimeRange(stats.startMillis, stats.endMillis)
    return ChartTimeRange(ranges.minOf { it.startMillis }, ranges.maxOf { it.endMillis })
}

/** Position from 0 to 1; a domain without duration places everything in the middle. */
internal fun ChartTimeRange.fractionOf(timeMillis: Long): Float {
    val span = endMillis - startMillis
    if (span <= 0) return 0.5f
    return ((timeMillis - startMillis).toDouble() / span).toFloat()
}

internal data class BpmAxis(val lower: Int, val upper: Int, val step: Int) {
    val ticks: List<Int> get() = (lower..upper step step).toList()

    /** 0 at the bottom of the axis, 1 at the top. */
    fun fractionOf(bpm: Int): Float = (bpm - lower).toFloat() / (upper - lower)
}

/** Round bounds containing both values with a small margin, in at most five intervals. */
internal fun bpmAxis(minBpm: Int, maxBpm: Int): BpmAxis {
    val low = (minBpm - 5).coerceAtLeast(0)
    val high = maxBpm + 5
    for (step in intArrayOf(5, 10, 20, 25, 50)) {
        val lower = low / step * step
        val upper = (high + step - 1) / step * step
        if ((upper - lower) / step <= 5) return BpmAxis(lower, upper, step)
    }
    return BpmAxis(low / 100 * 100, (high + 99) / 100 * 100, 100)
}
