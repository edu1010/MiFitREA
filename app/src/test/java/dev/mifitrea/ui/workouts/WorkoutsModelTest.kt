package dev.mifitrea.ui.workouts

import dev.mifitrea.domain.DemoSessions
import dev.mifitrea.domain.Pauses
import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.RouteOrigin
import dev.mifitrea.domain.Sample
import dev.mifitrea.domain.SampleSeries
import dev.mifitrea.domain.Source
import dev.mifitrea.domain.RoutePoint
import dev.mifitrea.domain.SampleType
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.Sport
import dev.mifitrea.domain.TimeInterval
import dev.mifitrea.domain.Totals
import dev.mifitrea.domain.WorkoutSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Duration
import java.time.Instant

/** Synthetic sessions only. */
class WorkoutsModelTest {
    private val base = Instant.parse("2026-01-01T12:00:00Z")
    private fun at(seconds: Long): Instant = base.plusSeconds(seconds)
    private fun split(times: List<Long>, pauses: List<TimeInterval>, maxGap: Long?) =
        splitByPausesAndGaps(times, pauses, maxGap?.let(Duration::ofSeconds)) { at(it) }

    private fun session(
        id: String,
        start: Instant,
        sport: Sport = Sport.OTHER,
    ) = WorkoutSession(
        key = SessionKey(DemoSessions.SOURCE.id, id),
        source = DemoSessions.SOURCE,
        sport = sport,
        interval = TimeInterval(start, start.plusSeconds(600)),
        zone = DemoSessions.MADRID,
    )

    @Test
    fun emptyInputHasNoSegments() {
        assertEquals(emptyList<List<Long>>(), split(emptyList(), emptyList(), 10))
        assertEquals(0, heartRateSegments(null, emptyList()).size)
        assertEquals(0, routeSegments(emptyList(), emptyList()).size)
    }

    @Test
    fun gapsSplitOnlyAboveTheLimit() {
        assertEquals(
            listOf(listOf(0L, 10L, 30L), listOf(51L)),
            split(listOf(0, 10, 30, 51), emptyList(), 20),
        )
        assertEquals(listOf(listOf(0L, 5000L)), split(listOf(0, 5000), emptyList(), null))
    }

    @Test
    fun noLineCrossesAPause() {
        val pause = listOf(TimeInterval(at(20), at(40)))
        // Samples recorded during the pause stay together, apart from the moving ones.
        assertEquals(
            listOf(listOf(0L, 10L), listOf(20L, 30L), listOf(40L, 50L)),
            split(listOf(0, 10, 20, 30, 40, 50), pause, null),
        )
        assertEquals(listOf(listOf(10L), listOf(45L)), split(listOf(10, 45), pause, null))
    }

    @Test
    fun demoIndoorHeartRateBreaksAtThePauseAndTheGap() {
        val session = DemoSessions.t01
        val segments = heartRateSegments(
            session.series(SampleType.HEART_RATE),
            documentedPauses(session),
        )
        assertEquals(3, segments.size)
        assertEquals(
            session.series(SampleType.HEART_RATE)!!.points.size,
            segments.sumOf { it.samples.size },
        )
    }

    @Test
    fun demoRouteBreaksAtBothPauses() {
        val session = DemoSessions.t02
        val segments = routeSegments(session.route!!.points, documentedPauses(session))
        assertEquals(3, segments.size)
        assertEquals(session.route!!.points.size, segments.sumOf { it.points.size })
    }

    @Test
    fun routeGapLimitFollowsTheUsualIntervalWithinBounds() {
        fun points(vararg seconds: Long) = seconds.map { RoutePoint(at(it), 0.0, 0.0) }
        assertEquals(Duration.ofSeconds(30), routeGapLimit(points(0, 1, 2, 3)))
        assertEquals(Duration.ofSeconds(60), routeGapLimit(points(0, 20, 40, 60)))
        assertEquals(Duration.ofMinutes(5), routeGapLimit(points(0, 3600)))
        assertEquals(2, routeSegments(points(0, 1, 2, 90, 91), emptyList()).size)
    }

    @Test
    fun historyIsCanonicalNewestFirstAndFilterable() {
        val duplicate = session("copy", at(0)).copy(duplicateOf = DemoSessions.t01.key)
        val all = DemoSessions.all + duplicate
        assertEquals(listOf(DemoSessions.t02, DemoSessions.t01), canonicalHistory(all))
        assertEquals(listOf(duplicate), duplicatesOf(all, DemoSessions.t01.key))
        assertEquals(listOf(Sport.INDOOR_RUN, Sport.OUTDOOR_WALK), sportsPresent(canonicalHistory(all)))
        assertEquals(
            listOf(DemoSessions.t01),
            historyByDay(all, Sport.INDOOR_RUN).flatMap { it.second },
        )
    }

    @Test
    fun daysUseTheSessionZone() {
        // 23:30 UTC is already the next day in Madrid.
        val late = session("late", Instant.parse("2026-01-01T23:30:00Z"))
        val noon = session("noon", base)
        val days = historyByDay(listOf(noon, late), null)
        assertEquals(listOf("2026-01-02", "2026-01-01"), days.map { it.first.toString() })
    }

    @Test
    fun paceUsesActiveTimeAndRecordedDistanceOnly() {
        // 45 min less 4 min of pauses over 3.2 km.
        assertEquals(769L, averagePaceSecondsPerKm(DemoSessions.t02))
        assertNull(averagePaceSecondsPerKm(DemoSessions.t01))
        assertNull(averagePaceSecondsPerKm(DemoSessions.t02.copy(pauses = Pauses.Unknown)))
        assertNull(averagePaceSecondsPerKm(DemoSessions.t02.copy(sport = Sport.OUTDOOR_CYCLING)))
        assertNull(
            averagePaceSecondsPerKm(DemoSessions.t02.copy(totals = Totals(distanceM = 0.0))),
        )
    }

    @Test
    fun aDemoRouteIsNeverCreditedToTheGps() {
        assertEquals(RouteOrigin.PHONE_GPS, DemoSessions.t02.route!!.origin)
        for (origin in RouteOrigin.entries) {
            assertEquals(RouteNote.SIMULATED, routeNote(Provenance.DEMO, origin))
        }
        assertEquals(RouteNote.PHONE_GPS, routeNote(Provenance.DIRECT, RouteOrigin.PHONE_GPS))
        assertEquals(RouteNote.DEVICE, routeNote(Provenance.IMPORTED, RouteOrigin.DEVICE))
    }

    @Test
    fun theDemoMarkOnlyCoversDemoSessions() {
        val real = WorkoutSession(
            key = SessionKey("test-direct", "1"),
            source = Source("test-direct", Provenance.DIRECT),
            sport = Sport.OTHER,
            interval = TimeInterval(base, at(60)),
            zone = DemoSessions.MADRID,
        )
        assertEquals(DemoMark.ALL, demoMark(DemoSessions.all))
        assertEquals(DemoMark.SOME, demoMark(DemoSessions.all + real))
        assertNull(demoMark(listOf(real)))
        assertNull(demoMark(emptyList()))
    }

    @Test
    fun heartRateWithoutANominalPeriodIsNotJoined() {
        val series = SampleSeries(
            SampleType.HEART_RATE,
            nominalPeriod = null,
            points = listOf(Sample(at(0), 100.0), Sample(at(1), 101.0), Sample(at(600), 102.0)),
        )
        assertEquals(listOf(1, 1, 1), heartRateSegments(series, emptyList()).map { it.samples.size })
    }

    @Test
    fun paceRejectsActiveTimeLongerThanTheSession() {
        val totals = Totals(distanceM = 1000.0, activeDuration = Duration.ofHours(2))
        assertNull(averagePaceSecondsPerKm(DemoSessions.t02.copy(totals = totals)))
    }
}
