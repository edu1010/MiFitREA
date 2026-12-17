package dev.mifitrea.ui.charts

/**
 * Input models for the detail charts. They do not depend on the domain layer.
 *
 * A segment is a run of contiguous data: consecutive items inside it are joined with a line and
 * nothing is ever drawn between two segments. The caller splits segments at pauses, signal loss
 * or any other gap.
 */
data class ChartRoutePoint(
    val latitude: Double,
    val longitude: Double,
    val timeMillis: Long? = null,
)

data class ChartRouteSegment(val points: List<ChartRoutePoint>)

data class ChartHeartRateSample(val timeMillis: Long, val bpm: Int)

data class ChartHeartRateSegment(val samples: List<ChartHeartRateSample>)

/** Instants in epoch milliseconds. Ranges that end before they start are ignored. */
data class ChartTimeRange(val startMillis: Long, val endMillis: Long)

private val PlausibleBpm = 1..300

internal val ChartRoutePoint.isValid: Boolean
    get() = latitude in -90.0..90.0 && longitude in -180.0..180.0

/** Drops invalid points. An invalid point breaks its segment instead of being bridged. */
internal fun cleanRoute(segments: List<ChartRouteSegment>): List<ChartRouteSegment> =
    segments.flatMap { splitOnInvalid(it.points) { point -> point.isValid } }
        .map(::ChartRouteSegment)

/** Sorts each segment by time. A sample outside 1..300 bpm counts as absent and breaks it. */
internal fun cleanHeartRate(segments: List<ChartHeartRateSegment>): List<ChartHeartRateSegment> =
    segments.flatMap { segment ->
        splitOnInvalid(segment.samples.sortedBy { it.timeMillis }) { it.bpm in PlausibleBpm }
    }
        .sortedBy { it.first().timeMillis }
        .map(::ChartHeartRateSegment)

private fun <T> splitOnInvalid(items: List<T>, isValid: (T) -> Boolean): List<List<T>> {
    val result = mutableListOf<List<T>>()
    var run = mutableListOf<T>()
    for (item in items) {
        if (isValid(item)) {
            run.add(item)
        } else if (run.isNotEmpty()) {
            result.add(run)
            run = mutableListOf()
        }
    }
    if (run.isNotEmpty()) result.add(run)
    return result
}
