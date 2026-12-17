package dev.mifitrea.ui.charts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** All coordinates are invented and sit in open ocean. */
class RouteProjectionTest {
    private fun segment(vararg points: Pair<Double, Double>) =
        ChartRouteSegment(points.map { ChartRoutePoint(it.first, it.second) })

    private fun project(vararg segments: ChartRouteSegment) =
        projectRoute(segments.toList(), width = 200f, height = 100f, padding = 10f)

    @Test
    fun emptyRouteProjectsNothing() {
        assertTrue(project().segments.isEmpty())
        assertTrue(cleanRoute(listOf(segment())).isEmpty())
    }

    @Test
    fun singleAndRepeatedPointsAreCentred() {
        val single = project(segment(10.0 to -30.0)).segments.single().single()
        assertEquals(100f, single.x, 0.01f)
        assertEquals(50f, single.y, 0.01f)

        val repeated = project(segment(10.0 to -30.0, 10.0 to -30.0)).segments.single()
        assertEquals(repeated[0], repeated[1])
        assertEquals(100f, repeated[0].x, 0.01f)
    }

    @Test
    fun keepsProportionsAwayFromTheEquator() {
        // At 60° a degree of longitude measures half a degree of latitude.
        val points = project(
            segment(59.995 to 0.0, 60.005 to 0.0),
            segment(60.0 to -0.01, 60.0 to 0.01),
        ).segments
        val northSouth = points[0][0].y - points[0][1].y
        val eastWest = points[1][1].x - points[1][0].x
        assertEquals(northSouth, eastWest, northSouth * 0.001f)
    }

    @Test
    fun extremesStayInsideThePaddingAndNorthIsUp() {
        val (start, end) = project(segment(0.0 to 0.0, 0.01 to 0.04)).segments.single()
        assertEquals(10f, start.x, 0.01f)
        assertEquals(190f, end.x, 0.01f)
        assertTrue(end.y < start.y)
        assertTrue(start.y <= 90f && end.y >= 10f)
    }

    @Test
    fun straightLinesUseTheOnlyAvailableDimension() {
        val vertical = project(segment(0.0 to 5.0, 0.01 to 5.0)).segments.single()
        assertEquals(100f, vertical[0].x, 0.01f)
        assertEquals(90f, vertical[0].y, 0.01f)
        assertEquals(10f, vertical[1].y, 0.01f)
    }

    @Test
    fun tinyExtentIsNotMagnified() {
        val projected = project(segment(0.0 to 0.0, 0.00001 to 0.0))
        assertEquals(80.0 / MinRouteSpanMeters, projected.pixelsPerMeter, 1e-9)
    }

    @Test
    fun crossingTheAntimeridianStaysCompact() {
        val points = project(segment(0.0 to 179.999, 0.0 to -179.999)).segments.single()
        assertEquals(10f, points[0].x, 0.01f)
        assertEquals(190f, points[1].x, 0.01f)
    }

    @Test
    fun invalidPointsSplitTheSegment() {
        val cleaned = cleanRoute(
            listOf(segment(1.0 to 1.0, Double.NaN to 1.0, 2.0 to 2.0, 91.0 to 0.0)),
        )
        assertEquals(listOf(1, 1), cleaned.map { it.points.size })
    }

    @Test
    fun viewSmallerThanThePaddingDoesNotInvertTheRoute() {
        val projected = projectRoute(listOf(segment(0.0 to 0.0, 1.0 to 1.0)), 10f, 10f, 20f)
        assertEquals(0.0, projected.pixelsPerMeter, 0.0)
        assertNull(scaleBarMeters(10.0 / projected.pixelsPerMeter))
    }

    @Test
    fun scaleBarUsesRoundLengths() {
        assertEquals(1, scaleBarMeters(1.0))
        assertEquals(20, scaleBarMeters(49.0))
        assertEquals(500, scaleBarMeters(999.0))
        assertEquals(2000, scaleBarMeters(2000.0))
        assertNull(scaleBarMeters(0.5))
    }
}
