package dev.mifitrea.ui.workouts

import dev.mifitrea.domain.DemoSessions
import dev.mifitrea.domain.Energy
import dev.mifitrea.domain.Pauses
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.Source
import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.Sport
import dev.mifitrea.domain.TimeInterval
import dev.mifitrea.domain.Totals
import dev.mifitrea.domain.WorkoutSession
import java.time.Duration
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic sessions only. */
class HistorySummaryTest {
    private val november = YearMonth.of(2026, 11)

    private fun session(
        id: String,
        start: String,
        sport: Sport = Sport.OTHER,
        totals: Totals = Totals(),
        zone: ZoneId = DemoSessions.MADRID,
    ) = WorkoutSession(
        key = SessionKey("test", id),
        source = Source("test", Provenance.DIRECT),
        sport = sport,
        interval = Instant.parse(start).let { TimeInterval(it, it.plusSeconds(600)) },
        zone = zone,
        pauses = Pauses.Unknown,
        totals = totals,
    )

    @Test
    fun demoTotalsFlagTheMissingDistance() {
        val summary = summarize(DemoSessions.all)
        assertEquals(2, summary.count)
        assertEquals(Duration.ofMinutes(59), summary.activeDuration.value)
        assertFalse(summary.activeDuration.incomplete)
        assertEquals(PartialTotal(3200.0, 1, 2), summary.distanceM)
        assertTrue(summary.distanceM.incomplete)
        assertEquals(PartialTotal(310.0, 2, 2), summary.activeKcal)
        assertEquals(listOf(Sport.INDOOR_RUN, Sport.OUTDOOR_WALK), summary.bySport.map { it.sport })
    }

    @Test
    fun missingFiguresAreNeverZero() {
        val summary = summarize(
            listOf(
                session("a", "2026-11-01T10:00:00Z", totals = Totals(energy = Energy(totalKcal = 90.0))),
                session("b", "2026-11-02T10:00:00Z"),
            ),
        )
        for (total in listOf(summary.activeDuration, summary.distanceM, summary.activeKcal)) {
            assertNull(total.value)
            assertEquals(0, total.known)
            assertFalse(total.incomplete)
        }
    }

    @Test
    fun aRecordedZeroIsAKnownValue() {
        val summary = summarize(
            listOf(session("a", "2026-11-01T10:00:00Z", totals = Totals(distanceM = 0.0))),
        )
        assertEquals(PartialTotal(0.0, 1, 1), summary.distanceM)
    }

    @Test
    fun duplicatesAreNotCounted() {
        val copy = session("copy", "2026-11-10T17:00:00Z", totals = Totals(distanceM = 5.0))
            .copy(duplicateOf = DemoSessions.t01.key)
        val all = DemoSessions.all + copy
        assertEquals(summarize(DemoSessions.all), summarize(all))
        assertEquals(2, sessionsIn(all, null, november).size)
        assertEquals(2, dailyActivity(all, november).sumOf { it.count })
    }

    @Test
    fun filtersBySportAndMonthTogether() {
        val october = session("o", "2026-10-05T10:00:00Z", Sport.INDOOR_RUN)
        val all = DemoSessions.all + october
        assertEquals(listOf(DemoSessions.t01, october), sessionsIn(all, Sport.INDOOR_RUN, null))
        assertEquals(listOf(DemoSessions.t01), sessionsIn(all, Sport.INDOOR_RUN, november))
        assertEquals(emptyList<WorkoutSession>(), sessionsIn(all, Sport.OUTDOOR_WALK, YearMonth.of(2026, 10)))
        assertEquals(november, latestMonth(all, Sport.INDOOR_RUN))
        assertNull(latestMonth(all, Sport.OTHER))
    }

    @Test
    fun theMonthIsTheLocalOneOfTheStart() {
        // Already November in Madrid, still October in UTC.
        val late = session("late", "2026-10-31T23:30:00Z")
        val utc = session("utc", "2026-10-31T23:30:00Z", zone = ZoneId.of("UTC"))
        assertEquals(listOf(late), sessionsIn(listOf(late, utc), null, november))
        assertEquals(1, dailyActivity(listOf(late), november).first().count)
    }

    @Test
    fun everyDayOfTheMonthAppearsAndPartialDaysSaySo() {
        val days = dailyActivity(
            DemoSessions.all + session("unknown", "2026-11-10T09:00:00Z"),
            november,
        )
        assertEquals(30, days.size)
        assertEquals(PartialTotal(Duration.ofMinutes(18), 1, 2), days[9].activeDuration)
        assertEquals(PartialTotal(Duration.ofMinutes(41), 1, 1), days[13].activeDuration)
        assertNull(days[0].activeDuration.value)
    }

    @Test
    fun monthNamesStartWithACapital() {
        assertEquals("November 2026", formatMonth(november, Locale.UK))
        assertEquals("Noviembre 2026", formatMonth(november, Locale.forLanguageTag("es-ES")))
    }
}
