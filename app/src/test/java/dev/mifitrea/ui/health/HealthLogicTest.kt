package dev.mifitrea.ui.health

import dev.mifitrea.domain.DemoSessions
import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.Source
import dev.mifitrea.domain.Sport
import dev.mifitrea.domain.TimeInterval
import dev.mifitrea.domain.Totals
import dev.mifitrea.domain.WorkoutSession
import dev.mifitrea.domain.scale.ScaleDemo
import dev.mifitrea.domain.scale.ScaleMetric
import dev.mifitrea.domain.scale.ScaleOrigin
import dev.mifitrea.domain.scale.ScaleReading
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthLogicTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val today = LocalDate.of(2026, 12, 16)

    private fun reading(id: String, day: Int, kg: Double, origin: ScaleOrigin = ScaleOrigin.DEVICE, bmi: Double? = null) =
        ScaleReading(
            id, today.minusDays(day.toLong()).atTime(8, 0).atZone(zone).toInstant(), zone, origin,
            buildMap { put(ScaleMetric.WEIGHT, kg); bmi?.let { put(ScaleMetric.BMI, it) } },
        )

    private fun session(id: String, provenance: Provenance, day: LocalDate, steps: Long? = null, kcal: Double? = null) = run {
        val source = Source(if (provenance == Provenance.DEMO) "demo" else "import-file", provenance, if (provenance == Provenance.IMPORTED) "archivo" else null)
        val start = day.atTime(10, 0).atZone(zone).toInstant()
        WorkoutSession(
            SessionKey(source.id, id), source, Sport.OUTDOOR_WALK, TimeInterval(start, start.plusSeconds(1800)), zone,
            pauses = dev.mifitrea.domain.Pauses.Documented(emptyList()),
            totals = Totals(steps = steps, energy = dev.mifitrea.domain.Energy(activeKcal = kcal)),
        )
    }

    // ---- demo and real never mix ----

    @Test
    fun realModeDropsDemoSessionsAndReadings() {
        val real = session("a", Provenance.IMPORTED, today)
        val demo = session("d", Provenance.DEMO, today)
        assertEquals(listOf(real), sessionsFor(listOf(real, demo), demo = false))
        assertEquals(listOf(demo), sessionsFor(listOf(real, demo), demo = true))
        val r = reading("r", 1, 70.0)
        val d = reading("d", 2, 60.0, ScaleOrigin.DEMO)
        assertEquals(listOf(r), readingsFor(listOf(d, r), demo = false))
        assertEquals(listOf(d), readingsFor(listOf(d, r), demo = true))
    }

    @Test
    fun duplicatesAreNotCounted() {
        val a = session("a", Provenance.IMPORTED, today)
        val b = a.copy(key = SessionKey("import-file", "b"), duplicateOf = a.key)
        assertEquals(listOf(a), sessionsFor(listOf(a, b), false))
    }

    // ---- workouts digest ----

    @Test
    fun digestSumsOnlyDeclaredValuesAndKeepsAbsenceNull() {
        val s = listOf(
            session("1", Provenance.IMPORTED, today, steps = 2000, kcal = 100.0),
            session("2", Provenance.IMPORTED, today.minusDays(2), steps = null, kcal = null),
            session("3", Provenance.IMPORTED, today.minusDays(9), steps = 999),
        )
        val d = workoutsDigest(s, today)
        assertEquals(2, d.count)
        assertEquals(2000L, d.steps)
        assertEquals(100.0, d.activeKcal!!, 0.0)
        assertEquals(3600L, d.activeSeconds)
        val none = workoutsDigest(listOf(session("3", Provenance.IMPORTED, today.minusDays(9), steps = 5)), today)
        assertEquals(0, none.count)
        assertNull(none.steps)
        assertNull(none.activeKcal)
        assertNotNull(none.latest)
    }

    // ---- weight ----

    @Test
    fun weightSummaryUsesLatestAndDifference() {
        val s = weightSummary(listOf(reading("b", 0, 71.5, bmi = 24.1), reading("a", 3, 72.0)))!!
        assertEquals(71.5, s.kg, 0.0)
        assertEquals(-0.5, s.deltaKg!!, 1e-9)
        assertEquals(24.1, s.bmi!!, 0.0)
        assertNull(weightSummary(listOf(reading("a", 3, 72.0)))!!.deltaKg)
        assertNull(weightSummary(emptyList()))
    }

    @Test
    fun demoScaleReadingsProduceASummary() {
        val s = weightSummary(readingsFor(ScaleDemo.readings(today, zone), demo = true))
        assertNotNull(s)
        assertEquals(ScaleOrigin.DEMO, s!!.origin)
        assertNull(weightSummary(readingsFor(ScaleDemo.readings(today, zone), demo = false)))
    }

    // ---- rings and goals ----

    @Test
    fun ringsNeverTurnAMissingValueIntoZeroOrMet() {
        assertNull(ringProgress(null, 8000.0))
        assertEquals(0.5f, ringProgress(4000.0, 8000.0)!!, 0f)
        assertEquals(1f, ringProgress(20000.0, 8000.0)!!, 0f)
        val goals = HealthGoals(steps = 8000, activeMinutes = 30, activeKcal = 300)
        assertEquals(0, goalsReached(DayActivity(today), goals))
        assertEquals(2, goalsReached(DayActivity(today, steps = 9000, activeMinutes = 30), goals))
    }

    @Test
    fun goalSummaryCountsOnlyCompleteDays() {
        val goals = HealthGoals(1000, 10, 100)
        val days = listOf(
            DayActivity(today, 1000, 10, 100.0),
            DayActivity(today.minusDays(1), 5000, 5, 100.0),
            DayActivity(today.minusDays(2), 5000, null, 500.0),
        )
        assertEquals(GoalSummary(1, 2), goalSummary(days, goals))
    }

    @Test
    fun weekComparisonNeedsBothWeeks() {
        val cur = (0..2).map { DayActivity(today.minusDays(it.toLong()), steps = 6000) }
        assertNull(weekComparison(cur, today))
        val prev = (7..8).map { DayActivity(today.minusDays(it.toLong()), steps = 4000) }
        val c = weekComparison(cur + prev, today)!!
        assertEquals(50, c.changePercent)
        // Day 14 is outside both weeks.
        assertNull(weekComparison(cur + DayActivity(today.minusDays(14), steps = 1), today))
    }

    @Test
    fun latestActivityIsTheNewestDay() {
        assertNull(latestActivity(emptyList()))
        val days = listOf(DayActivity(today.minusDays(3)), DayActivity(today))
        assertEquals(today, latestActivity(days)!!.day)
    }

    // ---- sleep ----

    @Test
    fun sleepSummaryOfDemoNight() {
        val night = HealthDemo.data(today, zone).sleep.last()
        val s = sleepSummary(night)
        assertEquals(Duration.ofMinutes(5), s.perStage.getValue(SleepStage.AWAKE))
        assertEquals(Duration.ofMinutes(50 + 40 + 60 + 55), s.perStage.getValue(SleepStage.LIGHT))
        assertEquals(1, s.awakenings)
        assertEquals(s.asleep, Duration.ofMinutes(50 + 70 + 40 + 30 + 60 + 35 + 45 + 55))
        assertTrue(s.efficiencyPercent!! in 90..100)
        assertTrue(stagePercents(s).values.sum() in 98..102)
    }

    @Test
    fun edgeAwakeSpansAreNotAwakenings() {
        val t = Instant.parse("2026-12-15T22:00:00Z")
        val spans = listOf(
            SleepSpan(SleepStage.AWAKE, t, t.plusSeconds(600)),
            SleepSpan(SleepStage.LIGHT, t.plusSeconds(600), t.plusSeconds(3600)),
            SleepSpan(SleepStage.AWAKE, t.plusSeconds(3600), t.plusSeconds(4000)),
        )
        val night = SleepNight(today, t, t.plusSeconds(4000), zone, spans)
        assertEquals(0, sleepSummary(night).awakenings)
        val empty = SleepNight(today, t, t, zone, emptyList())
        assertNull(sleepSummary(empty).efficiencyPercent)
        assertTrue(stagePercents(sleepSummary(empty)).isEmpty())
    }

    @Test
    fun bedtimeSpreadNeedsThreeNightsAndHandlesMidnight() {
        val nights = HealthDemo.data(today, zone).sleep
        assertNull(bedtimeSpreadMinutes(nights.take(2)))
        assertNotNull(bedtimeSpreadMinutes(nights))
        fun at(h: Int, m: Int, day: Int) = SleepNight(today.plusDays(day.toLong()), LocalDate.of(2026, 12, 10 + day).atTime(h, m).atZone(zone).toInstant(), LocalDate.of(2026, 12, 11 + day).atTime(7, 0).atZone(zone).toInstant(), zone, emptyList())
        // 23:50, 00:10 and 23:55 are 20 minutes apart, not 24 hours.
        assertEquals(20, bedtimeSpreadMinutes(listOf(at(23, 50, 0), at(0, 10, 1), at(23, 55, 2))))
    }

    // ---- series ----

    @Test
    fun seriesStatsAndLatestDay() {
        assertNull(seriesStats(emptyList()))
        val d = HealthDemo.data(today, zone)
        val pts = latestDayPoints(d.heartRate + TimedValue(today.minusDays(1).atTime(23, 0).atZone(zone).toInstant(), 200.0), zone)
        assertTrue(pts.all { it.time.atZone(zone).toLocalDate() == today })
        val st = seriesStats(pts)!!
        assertTrue(st.min <= st.avg && st.avg <= st.max)
        assertEquals(pts.last(), st.last)
    }

    @Test
    fun stressBandsAndVitality() {
        assertEquals(StressBand.RELAXED, stressBand(29.9))
        assertEquals(StressBand.NORMAL, stressBand(30.0))
        assertEquals(StressBand.MEDIUM, stressBand(60.0))
        assertEquals(StressBand.HIGH, stressBand(80.0))
        val v = listOf(VitalityDay(today, 10), VitalityDay(today.minusDays(6), 5), VitalityDay(today.minusDays(7), 99))
        assertEquals(15, vitalityWeek(v, today))
        assertNull(vitalityWeek(emptyList(), today))
    }

    @Test
    fun emptyHealthDataHasNoSeries() {
        val d = HealthData(HealthOrigin.DEVICE, zone)
        assertTrue(d.activity.isEmpty() && d.sleep.isEmpty() && d.heartRate.isEmpty())
        assertEquals(HealthOrigin.DEMO, HealthDemo.data(today, zone).origin)
    }

    @Test
    fun demoDataIsDeterministicAndCoversSevenDays() {
        val a = HealthDemo.data(today, zone)
        assertEquals(a, HealthDemo.data(today, zone))
        assertEquals(7, a.activity.size)
        assertEquals(today, a.activity.last().day)
        assertFalse(a.sleep.isEmpty())
    }

    // ---- layout ----

    @Test
    fun layoutMovesTogglesAndRoundTrips() {
        var l = HealthLayout()
        assertEquals(HealthCard.entries, l.order)
        l = l.move(HealthCard.SLEEP, -1)
        assertEquals(HealthCard.SLEEP, l.order[HealthCard.entries.indexOf(HealthCard.SLEEP) - 1])
        assertEquals(l, l.move(l.order.first(), -1))
        l = l.toggle(HealthCard.SPO2)
        assertFalse(HealthCard.SPO2 in l.visible)
        assertEquals(l, HealthLayout.decode(l.encode()))
        assertTrue(HealthCard.SPO2 in l.toggle(HealthCard.SPO2).visible)
    }

    @Test
    fun layoutDecodeToleratesOldOrBrokenSaves() {
        assertEquals(HealthLayout(), HealthLayout.decode(null))
        assertEquals(HealthLayout(), HealthLayout.decode(""))
        val l = HealthLayout.decode("SLEEP,NOPE,SLEEP,ACTIVITY;WEIGHT,XX")
        assertEquals(listOf(HealthCard.SLEEP, HealthCard.ACTIVITY), l.order.take(2))
        assertEquals(HealthCard.entries.size, l.order.size)
        assertEquals(setOf(HealthCard.WEIGHT), l.hidden)
    }
}
