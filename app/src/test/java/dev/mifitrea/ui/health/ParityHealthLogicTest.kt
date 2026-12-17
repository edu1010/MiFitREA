package dev.mifitrea.ui.health

import dev.mifitrea.domain.scale.ScaleMetric
import dev.mifitrea.domain.scale.ScaleOrigin
import dev.mifitrea.domain.scale.ScaleReading
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure rules of the parity views. Every value is invented. */
class ParityHealthLogicTest {
    private val today = LocalDate.of(2026, 12, 16)
    private val zone = ZoneId.of("Europe/Madrid")

    @Test fun `training load sums the recorded days and compares with the week before`() {
        val days = listOf(
            TrainingLoadDay(today, 40), TrainingLoadDay(today.minusDays(2), 30),
            TrainingLoadDay(today.minusDays(8), 50), TrainingLoadDay(today.minusDays(20), 99),
        )
        val week = loadWeek(days, today)!!
        assertEquals(70, week.total)
        assertEquals(2, week.recordedDays)
        assertEquals(50, week.previousTotal)
        assertEquals(Trend.UP, week.trend)
    }

    @Test fun `training load is absent without a record and has no trend without a previous week`() {
        assertNull(loadWeek(emptyList(), today))
        assertNull(loadWeek(listOf(TrainingLoadDay(today.minusDays(9), 10)), today))
        val only = loadWeek(listOf(TrainingLoadDay(today, 10)), today)!!
        assertNull(only.previousTotal)
        assertNull(only.trend)
    }

    @Test fun `vo2 view uses the latest reading and the change between periods`() {
        val readings = listOf(
            Vo2Reading(today.minusDays(10), 40.0), Vo2Reading(today.minusDays(9), 40.4),
            Vo2Reading(today.minusDays(2), 41.0),
        )
        val week = vo2View(readings, today, 7)!!
        assertEquals(41.0, week.latest.mlKgMin, 0.0)
        assertEquals(0.6, week.change!!, 1e-9)
        // Monthly: the previous window (30 days before) holds nothing, so there is no change.
        assertNull(vo2View(readings, today, 30)!!.change)
        assertNull(vo2View(emptyList(), today, 7))
    }

    @Test fun `period metric never turns a missing value into zero`() {
        assertNull(PeriodMetric(null, 5.0).changePercent)
        assertNull(PeriodMetric(5.0, null).changePercent)
        assertNull(PeriodMetric(5.0, 0.0).changePercent)
        assertEquals(20, PeriodMetric(6000.0, 5000.0).changePercent)
        assertEquals(-50, PeriodMetric(1.0, 2.0).changePercent)
    }

    @Test fun `period summary averages only recorded days and keeps both windows apart`() {
        val data = HealthData(
            HealthOrigin.DEMO, zone,
            activity = listOf(
                DayActivity(today, steps = 6000), DayActivity(today.minusDays(1), steps = 4000),
                DayActivity(today.minusDays(7), steps = 5000), DayActivity(today.minusDays(8), activeMinutes = 20),
            ),
        )
        val weights = listOf(
            weight("a", today.minusDays(9), 72.0), weight("b", today.minusDays(1), 71.0),
        )
        val s = periodSummary(data, weights, today, 7)
        assertEquals(5000.0, s.steps.current!!, 0.0)
        assertEquals(5000.0, s.steps.previous!!, 0.0)
        assertEquals(0, s.steps.changePercent)
        assertNull(s.activeMinutes.current)
        assertEquals(20.0, s.activeMinutes.previous!!, 0.0)
        assertNull(s.sleepMinutes.current)
        assertEquals(71.0, s.weightKg.current!!, 0.0)
        assertEquals(72.0, s.weightKg.previous!!, 0.0)
        assertTrue(s.hasAnything)
        assertEquals(false, periodSummary(null, emptyList(), today, 30).hasAnything)
    }

    @Test fun `heart zone times follow the share of the maximum`() {
        fun p(second: Long, bpm: Double) = TimedValue(Instant.ofEpochSecond(1_000_000 + second), bpm)
        val points = listOf(p(0, 80.0), p(60, 100.0), p(120, 120.0), p(180, 150.0), p(240, 170.0), p(300, 185.0))
        val t = zoneTimes(points, 200)!!
        assertEquals(Duration.ofSeconds(60), t.below)
        assertEquals(listOf(60L, 60L, 60L, 60L, 300L), t.zones.map { it.seconds })
        assertEquals(Duration.ofSeconds(600), t.total)
        assertNull(zoneTimes(emptyList(), 200))
        assertNull(zoneTimes(points, 0))
    }

    @Test fun `a long gap between readings is capped`() {
        val a = TimedValue(Instant.ofEpochSecond(0), 150.0)
        val b = TimedValue(Instant.ofEpochSecond(7200), 150.0)
        assertEquals(600L, zoneTimes(listOf(a, b), 200)!!.zones[2].seconds)
    }

    @Test fun `lowest reading is absent without points`() {
        assertNull(lowestReading(emptyList()))
        assertEquals(54, lowestReading(listOf(TimedValue(Instant.EPOCH, 54.4), TimedValue(Instant.EPOCH, 70.0))))
    }

    @Test fun `sleep efficiency skips nights without time in bed`() {
        fun night(day: LocalDate, bedMin: Long, asleepMin: Long): SleepNight {
            val start = day.atStartOfDay(zone).toInstant()
            val span = SleepSpan(SleepStage.LIGHT, start, start.plusSeconds(asleepMin * 60))
            return SleepNight(day, start, start.plusSeconds(bedMin * 60), zone, listOf(span))
        }
        val rows = sleepEfficiencies(listOf(night(today, 480, 432), night(today.minusDays(1), 0, 0), night(today.minusDays(2), 400, 300)))
        assertEquals(listOf(today.minusDays(2), today), rows.map { it.day })
        assertEquals(listOf(75, 90), rows.map { it.percent })
    }

    @Test fun `weight helpers convert units and list newest first`() {
        assertEquals(100.0, kgToUnit(100.0, false), 0.0)
        assertEquals(220.46, kgToUnit(100.0, true), 0.01)
        val rows = weightRows(listOf(weight("a", today.minusDays(3), 72.0), weight("b", today, 71.5)))
        assertEquals(listOf("b", "a"), rows.map { it.id })
        assertNull(suggestedWeightKg(rows))
        val withStandard = ScaleReading("c", Instant.EPOCH, zone, ScaleOrigin.DEMO, mapOf(ScaleMetric.WEIGHT to 70.0, ScaleMetric.STANDARD_WEIGHT to 68.0))
        assertEquals(68.0, suggestedWeightKg(listOf(withStandard))!!, 0.0)
    }

    @Test fun `demo extras are marked and keep gaps`() {
        val extras = ParityDemo.extras(today)
        assertEquals(HealthOrigin.DEMO, extras.origin)
        assertEquals("DEMO", extras.source)
        assertTrue(extras.trainingLoad.size < 28)
        assertTrue(extras.vo2.isNotEmpty())
    }

    private fun weight(id: String, day: LocalDate, kg: Double) =
        ScaleReading(id, day.atTime(8, 0).atZone(zone).toInstant(), zone, ScaleOrigin.DEVICE, mapOf(ScaleMetric.WEIGHT to kg))
}
