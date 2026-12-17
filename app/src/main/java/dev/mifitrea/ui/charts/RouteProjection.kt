package dev.mifitrea.ui.charts

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow

private const val EarthRadiusMeters = 6_371_008.8

/** Smallest extent that fills the view, so that a few metres of GPS noise are not magnified. */
internal const val MinRouteSpanMeters = 50.0

internal data class PlotPoint(val x: Float, val y: Float)

internal data class ProjectedRoute(
    val segments: List<List<PlotPoint>>,
    val pixelsPerMeter: Double,
)

/**
 * Local equirectangular projection, north up, with the same scale on both axes. It is meant for
 * workout-sized routes. [segments] must already be clean (see [cleanRoute]).
 */
internal fun projectRoute(
    segments: List<ChartRouteSegment>,
    width: Float,
    height: Float,
    padding: Float,
): ProjectedRoute {
    val points = segments.flatMap { it.points }
    if (points.isEmpty()) return ProjectedRoute(emptyList(), 0.0)

    val referenceLongitude = points.first().longitude
    val middleLatitude = (points.minOf { it.latitude } + points.maxOf { it.latitude }) / 2
    val longitudeFactor = cos(middleLatitude.toRadians())

    fun east(point: ChartRoutePoint): Double {
        // Shortest way round, so a route crossing the antimeridian stays together.
        val delta = (point.longitude - referenceLongitude + 540.0) % 360.0 - 180.0
        return delta.toRadians() * longitudeFactor * EarthRadiusMeters
    }

    fun north(point: ChartRoutePoint): Double = point.latitude.toRadians() * EarthRadiusMeters

    val minEast = points.minOf(::east)
    val maxEast = points.maxOf(::east)
    val minNorth = points.minOf(::north)
    val maxNorth = points.maxOf(::north)
    val availableWidth = (width - 2 * padding).coerceAtLeast(0f)
    val availableHeight = (height - 2 * padding).coerceAtLeast(0f)
    val scale = min(
        availableWidth / (maxEast - minEast).coerceAtLeast(MinRouteSpanMeters),
        availableHeight / (maxNorth - minNorth).coerceAtLeast(MinRouteSpanMeters),
    )
    val centerEast = (minEast + maxEast) / 2
    val centerNorth = (minNorth + maxNorth) / 2

    val projected = segments.map { segment ->
        segment.points.map { point ->
            PlotPoint(
                x = (width / 2 + (east(point) - centerEast) * scale).toFloat(),
                y = (height / 2 - (north(point) - centerNorth) * scale).toFloat(),
            )
        }
    }
    return ProjectedRoute(projected, scale)
}

/** Largest 1, 2 or 5 × 10ⁿ metres not above [maxMeters]; null below one metre. */
internal fun scaleBarMeters(maxMeters: Double): Int? {
    if (!maxMeters.isFinite() || maxMeters < 1.0) return null
    val magnitude = 10.0.pow(floor(log10(maxMeters)))
    val step = listOf(5.0, 2.0, 1.0).first { it * magnitude <= maxMeters }
    return (step * magnitude).toInt()
}

private fun Double.toRadians(): Double = this * PI / 180.0
