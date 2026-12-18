package dev.mifitrea.ui.workouts

import dev.mifitrea.domain.Pauses
import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.Sample
import dev.mifitrea.domain.SampleSeries
import dev.mifitrea.domain.SampleType
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.Source
import dev.mifitrea.domain.Sport
import dev.mifitrea.domain.TimeInterval
import dev.mifitrea.domain.WorkoutSession
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Invented numbers only. No domain, database or Android code is touched. */
class AdvancedWorkoutModelTest {
    private val base = Instant.parse("2026-01-01T12:00:00Z")
    private fun at(seconds: Long): Instant = base.plusSeconds(seconds)
    private fun pause(from: Long, to: Long) = TimeInterval(at(from), at(to))

    private fun series(type: SampleType, period: Long?, vararg points: Pair<Long, Double>) = SampleSeries(
        type,
        period?.let(Duration::ofSeconds),
        points.map { (second, value) -> Sample(at(second), value) },
    )

    private fun session(
        samples: List<SampleSeries> = emptyList(),
        pauses: Pauses = Pauses.Documented(emptyList()),
        sport: Sport = Sport.OUTDOOR_RUN,
    ) = WorkoutSession(
        key = SessionKey("test-source", "w1"),
        source = Source("test-source", Provenance.DIRECT),
        sport = sport,
        interval = TimeInterval(base, at(600)),
        zone = ZoneOffset.UTC,
        pauses = pauses,
        samples = samples,
    )

    private fun counts(segments: List<ValueSegment>) = segments.map { it.points.size }

    @Test
    fun noSeriesOrAnEmptyOneGivesNoSegments() {
        assertEquals(0, valueSegments(null, emptyList(), CADENCE_RANGE).size)
        assertEquals(0, valueSegments(series(SampleType.CADENCE, 10), emptyList(), CADENCE_RANGE).size)
    }

    @Test
    fun gapsOfMoreThanTwoPeriodsAndPausesSplitTheLine() {
        val s = series(SampleType.CADENCE, 10, 0L to 150.0, 10L to 151.0, 20L to 152.0, 60L to 150.0, 70L to 149.0)
        assertEquals(listOf(3, 2), counts(valueSegments(s, emptyList(), CADENCE_RANGE)))
        // Exactly two periods is still the same segment.
        val tight = series(SampleType.CADENCE, 10, 0L to 1.0, 20L to 2.0)
        assertEquals(listOf(2), counts(valueSegments(tight, emptyList(), CADENCE_RANGE)))
        val paused = series(SampleType.CADENCE, 10, 0L to 150.0, 10L to 151.0, 20L to 152.0, 30L to 153.0)
        // A pause between two samples cuts the line there.
        assertEquals(listOf(2, 2), counts(valueSegments(paused, listOf(pause(12, 18)), CADENCE_RANGE)))
        // A sample inside the pause is cut off from both sides.
        assertEquals(listOf(2, 1, 1), counts(valueSegments(paused, listOf(pause(12, 28)), CADENCE_RANGE)))
    }

    @Test
    fun withoutANominalPeriodNothingIsJoined() {
        val s = series(SampleType.SPEED, null, 0L to 2.0, 1L to 2.1, 2L to 2.2)
        assertEquals(listOf(1, 1, 1), counts(valueSegments(s, emptyList(), SPEED_RANGE)))
    }

    @Test
    fun implausibleOrMissingValuesBreakTheLineInsteadOfBeingBridged() {
        val s = series(
            SampleType.CADENCE, 10,
            0L to 150.0, 10L to 400.0, 20L to 152.0, 30L to Double.NaN, 40L to 154.0, 50L to 0.0,
        )
        // 400 and NaN count as absent. Zero cadence is a real reading and stays.
        assertEquals(listOf(1, 1, 2), counts(valueSegments(s, emptyList(), CADENCE_RANGE)))
        val negative = series(SampleType.SPEED, 10, 0L to -1.0, 10L to 2.0)
        assertEquals(listOf(1), counts(valueSegments(negative, emptyList(), SPEED_RANGE)))
    }

    @Test
    fun paceLeavesOutStandingStillInsteadOfDividingByZero() {
        val s = series(SampleType.SPEED, 10, 0L to 2.5, 10L to 0.0, 20L to 0.4, 30L to 4.0)
        val segments = valueSegments(s, emptyList(), SPEED_RANGE) { paceSecondsPerKm(it) }
        assertEquals(listOf(1, 1), counts(segments))
        assertEquals(400.0, segments[0].points[0].value, 1e-9)
        assertEquals(250.0, segments[1].points[0].value, 1e-9)
        assertNull(paceSecondsPerKm(0.0))
        assertNull(paceSecondsPerKm(MIN_PACE_SPEED_MPS - 0.01))
        assertEquals(2000.0, paceSecondsPerKm(MIN_PACE_SPEED_MPS)!!, 1e-9)
        assertEquals(9.0, kmPerHour(2.5), 1e-9)
    }

    @Test
    fun walkingAndRunningReadAsPaceTheRestAsSpeed() {
        assertEquals(SpeedView.PACE, speedViewFor(Sport.OUTDOOR_RUN))
        assertEquals(SpeedView.PACE, speedViewFor(Sport.INDOOR_WALK))
        assertEquals(SpeedView.KMH, speedViewFor(Sport.OUTDOOR_CYCLING))
        assertEquals(SpeedView.KMH, speedViewFor(Sport.FREE_TRAINING))
    }

    @Test
    fun statsCoverOnlyWhatWasKept() {
        assertNull(seriesStats(emptyList()))
        val s = series(SampleType.ALTITUDE, 10, 0L to 640.0, 10L to 655.5, 20L to 648.0)
        val stats = seriesStats(valueSegments(s, emptyList(), ALTITUDE_RANGE))!!
        assertEquals(640.0, stats.min, 0.0)
        assertEquals(655.5, stats.max, 0.0)
        assertEquals(3, stats.count)
        assertEquals(at(0).toEpochMilli(), stats.startMillis)
        assertEquals(at(20).toEpochMilli(), stats.endMillis)
    }

    @Test
    fun axisIsRoundAndContainsTheData() {
        val axis = niceAxis(150.0, 172.0)
        assertEquals(listOf(150.0, 160.0, 170.0, 180.0), axis.ticks)
        assertEquals(0.5f, axis.fractionOf(165.0), 1e-6f)
        assertTrue(axis.ticks.size - 1 <= 4)
        assertTrue(axis.lower <= 150.0 && axis.upper >= 172.0)
    }

    @Test
    fun aSingleValueStillGetsAMargin() {
        val axis = niceAxis(100.0, 100.0)
        assertTrue(axis.lower < 100.0 && axis.upper > 100.0)
        assertTrue(100.0 in axis.ticks)
        val zero = niceAxis(0.0, 0.0, floorAtZero = true)
        assertEquals(0.0, zero.lower, 0.0)
        assertTrue(zero.upper > 0.0)
    }

    @Test
    fun floorAtZeroOnlyAppliesToDataThatDoesNotCrossZero() {
        assertEquals(0.0, niceAxis(0.3, 0.3, floorAtZero = true).lower, 0.0)
        assertTrue(niceAxis(0.3, 0.3).lower < 0.0)
        assertTrue(niceAxis(-3.0, 2.0, floorAtZero = true).lower < 0.0)
    }

    @Test
    fun paceAxisUsesStepsOfWholeSecondsAndMinutes() {
        val axis = niceAxis(300.0, 400.0, steps = PaceSteps)
        assertEquals(30.0, axis.step, 0.0)
        assertEquals(300.0, axis.lower, 0.0)
        assertEquals(420.0, axis.upper, 0.0)
        assertTrue(axis.ticks.all { it % 5.0 == 0.0 })
    }

    @Test
    fun aPauseIsReportedAndAGapItExplainsIsNot() {
        val inPause = series(SampleType.CADENCE, 10, *(0L..90L step 10).map { it to 150.0 }.toTypedArray(), 170L to 150.0)
        val s = session(listOf(inPause), Pauses.Documented(listOf(pause(100, 160))))
        val result = interruptionsOf(s)
        assertTrue(result.pausesRecorded)
        assertEquals(1, result.pauses.size)
        assertEquals(Duration.ofSeconds(60), result.pausedTotal)
        // The 80 s without samples is 60 s of pause plus 20 s, which is not more than two periods.
        assertTrue(result.gaps.isEmpty())
        assertFalse(result.isEmpty)
    }

    @Test
    fun timeOutsideAPauseCountsAsAGapOnceItPassesTwoPeriods() {
        val points = (0L..90L step 10).map { it to 150.0 }.toTypedArray()
        val s = session(
            listOf(
                series(SampleType.CADENCE, 10, *points, 175L to 150.0),
                series(SampleType.HEART_RATE, 10, *points, 175L to 120.0),
                series(SampleType.SPEED, null, 0L to 2.0, 400L to 2.0),
            ),
            Pauses.Documented(listOf(pause(100, 160))),
        )
        val gaps = interruptionsOf(s).gaps
        assertEquals(1, gaps.size)
        assertEquals(TimeInterval(at(90), at(175)), gaps[0].interval)
        // The same stretch seen by two series is one gap; a series without a period adds none.
        assertEquals(setOf(SampleType.CADENCE, SampleType.HEART_RATE), gaps[0].types)
    }

    @Test
    fun unknownPausesAreNotTheSameAsNoPauses() {
        val unknown = interruptionsOf(session(pauses = Pauses.Unknown))
        assertFalse(unknown.pausesRecorded)
        assertTrue(unknown.isEmpty)
        val none = interruptionsOf(session())
        assertTrue(none.pausesRecorded)
        assertTrue(none.isEmpty)
        assertEquals(Duration.ZERO, none.pausedTotal)
    }

    @Test
    fun onlyZeroToTenIsARating() {
        assertNull(validEffort(null))
        assertNull(validEffort(-1))
        assertNull(validEffort(11))
        assertEquals(0, validEffort(0))
        assertEquals(10, validEffort(10))
    }

    @Test
    fun theStorageNameHidesTheWorkoutIdentifiers() {
        val a = effortKey(SessionKey("band10-ble", "secret-id-1"))
        val b = effortKey(SessionKey("band10-ble", "secret-id-2"))
        assertEquals(a, effortKey(SessionKey("band10-ble", "secret-id-1")))
        assertNotEquals(a, b)
        assertEquals("effort.".length + 32, a.length)
        assertTrue(a.startsWith("effort."))
        assertFalse(a.contains("secret") || a.contains("band10"))
        // Source and id cannot be shifted into one another.
        assertNotEquals(effortKey(SessionKey("ab", "c")), effortKey(SessionKey("a", "bc")))
    }
}
